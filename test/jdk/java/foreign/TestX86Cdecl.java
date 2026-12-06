/*
 * Copyright (c) 2020, 2024, Oracle and/or its affiliates. All rights reserved.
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
 * @summary Check i386 register and indirect aggregate returns across repeated C callbacks
 * @requires vm.flavor != "zero" & (os.arch == "x86" | os.arch == "i386")
 * @requires os.family == "windows" | os.family == "linux"
 * @run main/othervm/native --enable-native-access=ALL-UNNAMED TestX86Cdecl
 */

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

public class TestX86Cdecl {
    static final MemoryLayout PAIR = MemoryLayout.structLayout(JAVA_INT, JAVA_INT);
    static final MemoryLayout TRIPLE = MemoryLayout.structLayout(JAVA_INT, JAVA_INT, JAVA_INT);

    static MemorySegment small(int i, MemorySegment pair) {
        pair.set(JAVA_INT, 0, pair.get(JAVA_INT, 0) + i);
        return pair;
    }

    static MemorySegment large(MemorySegment triple, int i) {
        if (i == 16) {
            System.gc();
        }
        triple.set(JAVA_INT, 8, triple.get(JAVA_INT, 8) - i);
        return triple;
    }

    public static void main(String[] args) throws Throwable {
        System.loadLibrary("TestX86Cdecl");
        Linker linker = Linker.nativeLinker();
        var lookup = MethodHandles.lookup();
        var small = lookup.findStatic(TestX86Cdecl.class, "small",
                MethodType.methodType(MemorySegment.class, int.class, MemorySegment.class));
        var large = lookup.findStatic(TestX86Cdecl.class, "large",
                MethodType.methodType(MemorySegment.class, MemorySegment.class, int.class));
        var verify = linker.downcallHandle(SymbolLookup.loaderLookup().findOrThrow("verify_callbacks"),
                FunctionDescriptor.of(TRIPLE, PAIR, ADDRESS, ADDRESS));
        try (var arena = Arena.ofConfined()) {
            var seed = arena.allocateFrom(JAVA_INT, 3, -5);
            var smallStub = linker.upcallStub(small, FunctionDescriptor.of(PAIR, JAVA_INT, PAIR), arena);
            var largeStub = linker.upcallStub(large, FunctionDescriptor.of(TRIPLE, TRIPLE, JAVA_INT), arena);
            var result = (MemorySegment) verify.invokeExact((SegmentAllocator) arena, seed, smallStub, largeStub);
            int sum = 32 * 33 / 2;
            if (result.get(JAVA_INT, 0) != 33 * 3 + sum || result.get(JAVA_INT, 4) != 33 * -5
                    || result.get(JAVA_INT, 8) != -sum) {
                throw new AssertionError(java.util.Arrays.toString(result.toArray(JAVA_INT)));
            }
        }
    }
}
