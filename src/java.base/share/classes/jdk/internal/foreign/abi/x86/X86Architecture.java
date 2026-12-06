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

import jdk.internal.foreign.abi.ABIDescriptor;
import jdk.internal.foreign.abi.Architecture;
import jdk.internal.foreign.abi.StubLocations;
import jdk.internal.foreign.abi.VMStorage;

final class X86Architecture implements Architecture {
    private X86Architecture() {}

    // Keep storage type indices in sync with vmstorage_x86.hpp.
    static final class StorageType {
        static final byte INTEGER = 0;
        static final byte X87 = 2;
        static final byte STACK = 3;
        static final byte PLACEHOLDER = 4;
    }

    private static final short REG32_MASK = 0b0111;
    private static final short REG64_MASK = 0b1111;
    // Also consumed by the i386 upcall stub to emit ret 4 for a System V hidden result.
    private static final short SYSV_SRET_MASK = REG32_MASK | 0x10;

    static final VMStorage EAX = reg(0, "eax");
    static final VMStorage SRET = new VMStorage(StorageType.INTEGER, SYSV_SRET_MASK, 0, "eax (sret)");
    static final VMStorage EDX_EAX = new VMStorage(StorageType.INTEGER, REG64_MASK, 0, "edx:eax");
    static final VMStorage ST0 = new VMStorage(StorageType.X87, (short) 1, 0, "st(0)");
    private static final VMStorage[] NONE = {};
    static final ABIDescriptor CDECL = new ABIDescriptor(new X86Architecture(),
            new VMStorage[][] { NONE, NONE }, new VMStorage[][] { { EAX, reg(2, "edx") }, NONE, { ST0 } },
            new VMStorage[][] { { EAX, reg(1, "ecx"), reg(2, "edx") }, NONE },
            16, 0, reg(6, "esi"), reg(7, "edi"),
            StubLocations.TARGET_ADDRESS.storage(StorageType.PLACEHOLDER),
            StubLocations.RETURN_BUFFER.storage(StorageType.PLACEHOLDER),
            StubLocations.CAPTURED_STATE_BUFFER.storage(StorageType.PLACEHOLDER));

    private static VMStorage reg(int index, String name) {
        return new VMStorage(StorageType.INTEGER, REG32_MASK, index, name);
    }

    static VMStorage stack(int offset, int width) {
        return new VMStorage(StorageType.STACK, (short) width, offset);
    }

    @Override
    public boolean isStackType(int type) {
        return type == StorageType.STACK;
    }

    @Override
    public int typeSize(int type) {
        return switch (type) {
            case StorageType.INTEGER -> 4;
            case StorageType.X87 -> 10;
            default -> throw new IllegalArgumentException("Unexpected storage type: " + type);
        };
    }
}
