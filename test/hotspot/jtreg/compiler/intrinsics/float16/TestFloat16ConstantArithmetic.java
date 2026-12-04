/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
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
 * @summary C2 must handle constant Float16 arithmetic when conversion stubs are unavailable
 * @requires vm.compiler2.enabled
 * @requires vm.simpleArch == "x86" | vm.simpleArch == "x64"
 * @modules jdk.incubator.vector
 * @run main/othervm -Xbatch -XX:-TieredCompilation -XX:CompileThreshold=100
 *                   -XX:CompileCommand=compileonly,TestFloat16ConstantArithmetic::check
 *                   TestFloat16ConstantArithmetic
 * @run main/othervm -Xbatch -XX:-TieredCompilation -XX:CompileThreshold=100
 *                   -XX:CompileCommand=compileonly,TestFloat16ConstantArithmetic::check
 *                   -XX:+UnlockDiagnosticVMOptions -XX:DisableIntrinsic=_float16ToFloat
 *                   TestFloat16ConstantArithmetic
 */

import jdk.incubator.vector.Float16;

public class TestFloat16ConstantArithmetic {
    private static void check() {
        Float16 four = Float16.shortBitsToFloat16((short) 0x4400);
        Float16 two = Float16.shortBitsToFloat16((short) 0x4000);
        Float16 one = Float16.shortBitsToFloat16((short) 0x3c00);
        if (Float16.float16ToRawShortBits(Float16.sqrt(four)) != 0x4000) {
            throw new AssertionError("sqrt(4) != 2");
        }
        if (Float16.float16ToRawShortBits(Float16.fma(two, two, one)) != 0x4500) {
            throw new AssertionError("fma(2, 2, 1) != 5");
        }
    }

    public static void main(String[] args) {
        for (int i = 0; i < 2_000; i++) {
            check();
        }
    }
}
