/*
 * Copyright (c) 2026, Glavo. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.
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

/*
 * @test
 * @summary Verify Encore's stdcall option for downcalls, callbacks, and invalid option combinations
 * @requires jdk.foreign.linker != "UNSUPPORTED" & jdk.foreign.linker != "FALLBACK"
 * @run main/othervm/native --enable-native-access=ALL-UNNAMED TestStdcall
 */

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandles;
import java.util.Arrays;
import jdk.encore.foreign.ExtendedLinkerOptions;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

public class TestStdcall {
    private static final MemoryLayout TRIPLE = MemoryLayout.structLayout(JAVA_INT, JAVA_INT, JAVA_INT);

    public static MemorySegment advance(MemorySegment value, int i) {
        value.set(JAVA_INT, 0, value.get(JAVA_INT, 0) + i);
        value.set(JAVA_INT, 4, value.get(JAVA_INT, 4) - 1);
        return value;
    }

    public static void main(String[] args) throws Throwable {
        Linker linker = Linker.nativeLinker();
        var stdcall = ExtendedLinkerOptions.stdcall();
        var callbackDesc = FunctionDescriptor.of(TRIPLE, TRIPLE, JAVA_INT);
        var callback = MethodHandles.lookup().findStatic(TestStdcall.class, "advance", callbackDesc.toMethodType());
        var variadic = Linker.Option.firstVariadicArg(1);
        var variadicDesc = FunctionDescriptor.ofVoid(JAVA_INT);
        try (Arena arena = Arena.ofConfined()) {
            if (!System.getProperty("os.name").startsWith("Windows")) {
                expectRejected(() -> linker.downcallHandle(callbackDesc, stdcall));
                expectRejected(() -> linker.upcallStub(callback, callbackDesc, arena, stdcall));
                return;
            }

            expectRejected(() -> linker.downcallHandle(variadicDesc, stdcall, variadic));
            expectRejected(() -> linker.downcallHandle(variadicDesc, variadic, stdcall));
            expectRejected(() -> linker.downcallHandle(variadicDesc, stdcall, stdcall));
            var kernel32 = SymbolLookup.libraryLookup("kernel32.dll", arena);
            var getPid = linker.downcallHandle(kernel32.findOrThrow("GetCurrentProcessId"),
                    FunctionDescriptor.of(JAVA_INT), stdcall);
            if (Integer.toUnsignedLong((int) getPid.invokeExact()) != ProcessHandle.current().pid()) {
                throw new AssertionError("Unexpected process ID");
            }
            System.loadLibrary("TestStdcall");
            var getter = linker.downcallHandle(SymbolLookup.loaderLookup().findOrThrow("get_round_trip"),
                    FunctionDescriptor.of(ADDRESS));
            var entry = (MemorySegment) getter.invokeExact();
            var roundTrip = linker.downcallHandle(entry, FunctionDescriptor.of(TRIPLE, TRIPLE, ADDRESS), stdcall);
            var stub = linker.upcallStub(callback, callbackDesc, arena, stdcall);
            var initial = arena.allocateFrom(JAVA_INT, -5, 10, 87);
            var result = (MemorySegment) roundTrip.invokeExact((SegmentAllocator) arena, initial, stub);
            int[] actual = result.toArray(JAVA_INT);
            if (!Arrays.equals(actual, new int[] { 523, -22, 87 })) {
                throw new AssertionError(Arrays.toString(actual));
            }
        }
    }

    private static void expectRejected(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected IllegalArgumentException");
    }
}
