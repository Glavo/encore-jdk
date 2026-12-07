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

package compiler.floatingpoint;

/*
 * @test
 * @summary Check x87 double arithmetic and SSE scalar float results on IA-32
 * @requires vm.simpleArch == "x86" & vm.compiler1.enabled & vm.compiler2.enabled
 * @run main/othervm -XX:UseSSE=1 -Xint compiler.floatingpoint.TestSSE1
 * @run main/othervm -XX:UseSSE=1 -Xbatch -XX:TieredStopAtLevel=1 compiler.floatingpoint.TestSSE1
 * @run main/othervm -XX:UseSSE=1 -Xbatch -XX:-TieredCompilation compiler.floatingpoint.TestSSE1
 */

public class TestSSE1 {
    private static final double CONSTANT_OPERAND = Double.longBitsToDouble(0x0010000000000001L);
    private static volatile double operand = 0x1.0000000000001p-1022;
    private static volatile double multiplier = 0x1.0000000000004p-1;
    private static volatile double divisor = 0x1.ffffffffffffep0;
    private static volatile double large = Double.MAX_VALUE;
    private static volatile float halfUlp = 0x1p-24f;
    private static volatile int one = 1;

    private static void check(long expected, double actual) {
        long bits = Double.doubleToRawLongBits(actual);
        if (bits != expected) {
            throw new AssertionError(Long.toHexString(expected) + " != " + Long.toHexString(bits));
        }
    }

    public static void main(String[] args) {
        for (int i = 0; i < 20_000; i++) {
            check(0x0008000000000003L, operand * multiplier);
            check(0x0008000000000001L, operand / divisor);
            check(0x0008000000000003L, CONSTANT_OPERAND * 0x1.0000000000004p-1);
            check(0x0008000000000001L, CONSTANT_OPERAND / 0x1.ffffffffffffep0);
            check(0x7ff0000000000000L, (large * 2.0) * 0.5);
            check(0x8000000000000000L, -operand % operand);
            check(0xbff0000010000000L, (double) -one + -halfUlp);
            if ((1.0f + halfUlp) - 1.0f != 0.0f) {
                throw new AssertionError("Incorrect float rounding");
            }
        }
    }
}
