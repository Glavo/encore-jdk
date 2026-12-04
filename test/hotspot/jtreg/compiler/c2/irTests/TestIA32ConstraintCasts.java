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
 * @summary Verify that IA-32 emits checked constraint casts for int and long values
 * @requires vm.debug & vm.compiler2.enabled & vm.simpleArch == "x86"
 * @library /test/lib /
 * @run driver compiler.c2.irTests.TestIA32ConstraintCasts
 */

package compiler.c2.irTests;

import java.util.Objects;
import compiler.lib.ir_framework.CompilePhase;
import compiler.lib.ir_framework.IR;
import compiler.lib.ir_framework.Run;
import compiler.lib.ir_framework.Test;
import compiler.lib.ir_framework.TestFramework;
import jdk.test.lib.Asserts;

public class TestIA32ConstraintCasts {
    private static final long[] INDICES = {
        0L, 0x7fff_ffffL, 0x8000_0000L, 0xffff_ffffL,
        0x1_0000_0000L, 0x1_7fff_ffffL, 0x1_8000_0000L
    };

    public static void main(String[] args) {
        TestFramework.runWithFlags("-XX:+UnlockDiagnosticVMOptions", "-XX:VerifyConstraintCasts=2");
    }

    @Test
    @IR(counts = { "castII_checked", "> 0" }, phase = CompilePhase.FINAL_CODE)
    public static int checkInt(int index) {
        return Objects.checkIndex(index, 0x7fff_0001);
    }

    @Test
    @IR(counts = { "castLL_checked", "> 0" }, phase = CompilePhase.FINAL_CODE)
    public static long checkLong(long index) {
        return Objects.checkIndex(index, 0x1_8000_0001L);
    }

    @Run(test = { "checkInt", "checkLong" })
    public static void run() {
        Asserts.assertEquals(checkInt(0), 0);
        Asserts.assertEquals(checkInt(0x7fff_0000), 0x7fff_0000);
        for (long index : INDICES) {
            Asserts.assertEquals(checkLong(index), index);
        }
    }
}
