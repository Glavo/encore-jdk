/*
 * Copyright (c) 2020, 2025, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

package jdk.internal.foreign.abi.x86;

import java.lang.foreign.AddressLayout;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.List;

import jdk.internal.foreign.Utils;
import jdk.internal.foreign.abi.AbstractLinker.UpcallStubFactory;
import jdk.internal.foreign.abi.Binding;
import jdk.internal.foreign.abi.CallingSequence;
import jdk.internal.foreign.abi.CallingSequenceBuilder;
import jdk.internal.foreign.abi.DowncallLinker;
import jdk.internal.foreign.abi.LinkerOptions;
import jdk.internal.foreign.abi.SharedUtils;
import jdk.internal.foreign.abi.VMStorage;

import static java.lang.foreign.ValueLayout.ADDRESS;

/** Arranges word-sized stack arguments for the i386 System V and Win32 C ABIs. */
public final class CallArranger {
    public static final CallArranger SYS_V = new CallArranger(false);
    public static final CallArranger WINDOWS = new CallArranger(true);

    private final boolean returnsSmallStructsInRegisters;

    private CallArranger(boolean returnsSmallStructsInRegisters) {
        this.returnsSmallStructsInRegisters = returnsSmallStructsInRegisters;
    }

    public record Bindings(CallingSequence callingSequence, boolean isInMemoryReturn, int calleePopBytes) {}

    @SuppressWarnings("restricted")
    public Bindings getBindings(MethodType type, FunctionDescriptor desc, boolean forUpcall, LinkerOptions options) {
        var builder = new CallingSequenceBuilder(X86Architecture.CDECL, forUpcall, options);
        var calculator = new BindingCalculator(forUpcall, options.allowsHeapAccess());
        var result = desc.returnLayout().orElse(null);
        boolean indirect = result instanceof GroupLayout && !(returnsSmallStructsInRegisters
                && result.byteSize() <= 8 && Long.bitCount(result.byteSize()) == 1);
        if (indirect) {
            // The caller can supply a stack temporary with only word alignment.
            // The upcall copies the result into it as bytes.
            var pointer = ADDRESS.withTargetLayout(MemoryLayout.sequenceLayout(result.byteSize(), ValueLayout.JAVA_BYTE));
            builder.addArgumentBindings(MemorySegment.class, pointer, calculator.argumentBindings(pointer));
            if (forUpcall) {
                builder.setReturnBindings(MemorySegment.class, ADDRESS,
                        calculator.bindings(ADDRESS, X86Architecture.EAX, false));
            }
        } else if (result != null) {
            VMStorage register;
            if (result instanceof ValueLayout.OfDouble || result instanceof ValueLayout.OfFloat) {
                register = X86Architecture.ST0;
            } else {
                register = result.byteSize() == 8 ? X86Architecture.EDX_EAX : X86Architecture.EAX;
            }
            builder.setReturnBindings(type.returnType(), result, calculator.bindings(result, register, !forUpcall));
        }
        for (int i = 0; i < type.parameterCount(); i++) {
            MemoryLayout layout = desc.argumentLayouts().get(i);
            builder.addArgumentBindings(type.parameterType(i), layout, calculator.argumentBindings(layout));
        }
        // System V pops the hidden result pointer. Win32 stdcall pops every argument,
        // including that pointer and the rounded stack slots of by-value aggregates.
        int calleePopBytes = options.isStdcall() ? calculator.offset
                : (this == SYS_V && indirect ? (int) ADDRESS.byteSize() : 0);
        return new Bindings(builder.build(), indirect, calleePopBytes);
    }

    public MethodHandle arrangeDowncall(MethodType type, FunctionDescriptor desc, LinkerOptions options) {
        Bindings bindings = getBindings(type, desc, false, options);
        var handle = new DowncallLinker(X86Architecture.CDECL, bindings.callingSequence()).getBoundMethodHandle();
        if (bindings.isInMemoryReturn()) {
            return SharedUtils.adaptDowncallForIMR(handle, desc, bindings.callingSequence());
        }
        return handle;
    }

    public UpcallStubFactory arrangeUpcall(MethodType type, FunctionDescriptor desc, LinkerOptions options) {
        Bindings bindings = getBindings(type, desc, true, options);
        return SharedUtils.arrangeUpcallHelper(type, bindings.isInMemoryReturn(), false,
                X86Architecture.CDECL, bindings.callingSequence(), bindings.calleePopBytes());
    }

    private static final class BindingCalculator {
        private final boolean upcall;
        private final boolean heapAccess;
        private int offset;

        BindingCalculator(boolean upcall, boolean heapAccess) {
            this.upcall = upcall;
            this.heapAccess = heapAccess;
        }

        private static Class<?> carrier(MemoryLayout layout) {
            return layout instanceof ValueLayout value ? value.carrier() : MemorySegment.class;
        }

        private VMStorage stack(int width) {
            var storage = X86Architecture.stack(offset, width);
            offset = Math.addExact(offset, (width + 3) & ~3);
            return storage;
        }

        private List<Binding> argumentBindings(MemoryLayout layout) {
            if (layout instanceof GroupLayout) {
                // A by-value aggregate needs one Java int carrier for each cdecl stack word.
                if (layout.byteSize() == 0 || layout.byteSize() > 255 * 4) {
                    throw new IllegalArgumentException("Unsupported i386 aggregate argument size: " + layout.byteSize());
                }
                var b = Binding.builder();
                if (upcall) {
                    b.allocate(layout);
                }
                for (long pos = 0; pos < layout.byteSize(); pos += 4) {
                    int width = (int) Math.min(4, layout.byteSize() - pos);
                    Class<?> type = SharedUtils.primitiveCarrierForSize(width, false);
                    var slot = stack(4);
                    if (upcall || pos + width < layout.byteSize()) {
                        b.dup();
                    }
                    if (upcall) {
                        b.vmLoad(slot, type).bufferStore(pos, type, width);
                    } else {
                        b.bufferLoad(pos, type, width).vmStore(slot, type);
                    }
                }
                return b.build();
            } else {
                return bindings(layout, stack(Math.max(4, Math.toIntExact(layout.byteSize()))), upcall);
            }
        }

        private List<Binding> bindings(MemoryLayout layout, VMStorage storage, boolean box) {
            var b = Binding.builder();
            if (layout instanceof AddressLayout address) {
                if (box) {
                    b.vmLoad(storage, long.class).boxAddressRaw(Utils.pointeeByteSize(address), Utils.pointeeByteAlign(address));
                } else if (heapAccess && storage.type() == X86Architecture.StorageType.STACK) {
                    b.dup().segmentBase().vmStore(storage, Object.class).segmentOffsetAllowHeap().vmStore(null, long.class);
                } else {
                    b.unboxAddress().vmStore(storage, long.class);
                }
            } else if (layout instanceof GroupLayout) {
                var type = SharedUtils.primitiveCarrierForSize(layout.byteSize(), false);
                if (box) {
                    b.allocate(layout).dup().vmLoad(storage, type).bufferStore(0, type);
                } else {
                    b.bufferLoad(0, type).vmStore(storage, type);
                }
            } else if (box) {
                b.vmLoad(storage, carrier(layout));
            } else {
                b.vmStore(storage, carrier(layout));
            }
            return b.build();
        }
    }
}
