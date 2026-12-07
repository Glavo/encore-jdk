/*
 * Copyright (c) 2024, 2025, Oracle and/or its affiliates. All rights reserved.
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

package compiler.gcbarriers;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import jdk.incubator.vector.IntVector;
import jdk.test.whitebox.WhiteBox;

/*
 * @test
 * @summary Check reference operations across G1 barrier runtime calls during concurrent marking
 * @requires vm.gc.G1 & vm.compiler2.enabled
 * @modules jdk.incubator.vector
 * @library /test/lib
 * @build jdk.test.whitebox.WhiteBox
 * @run driver jdk.test.lib.helpers.ClassFileInstaller jdk.test.whitebox.WhiteBox
 * @run main/othervm -Xbootclasspath/a:. -XX:+UnlockDiagnosticVMOptions -XX:+WhiteBoxAPI
 *      -Xms64m -Xmx64m -XX:+UseG1GC -XX:G1SATBBufferSize=1 -XX:G1UpdateBufferSize=1
 *      -XX:-TieredCompilation -Xbatch -XX:CompileCommand=dontinline,*TestG1BarrierSlowPath::update
 *      compiler.gcbarriers.TestG1BarrierSlowPath
 */

public class TestG1BarrierSlowPath {
    private static final VarHandle ELEMENT = MethodHandles.arrayElementVarHandle(Object[].class);

    private static double update(Object[] array, int index, Object expected,
                                 WeakReference<Object> ref, double sum) {
        Object next = ref.get();
        if (next == null || next == expected) {
            throw new AssertionError("Incorrect referent");
        }
        if (!ELEMENT.compareAndSet(array, index, expected, next) ||
            ELEMENT.compareAndSet(array, index, expected, next)) {
            throw new AssertionError("Incorrect CAS result");
        }
        if (ELEMENT.compareAndExchange(array, index, expected, next) != next ||
            ELEMENT.compareAndExchange(array, index, next, expected) != next) {
            throw new AssertionError("Incorrect compare-and-exchange witness");
        }
        if (ELEMENT.getAndSet(array, index, next) != expected) {
            throw new AssertionError("Incorrect exchange result");
        }
        array[index] = expected;
        return sum + index;
    }

    private static void exchangeAll(Object[] array, Object expected, Object next) {
        var species = IntVector.SPECIES_PREFERRED;
        var lanes = IntVector.zero(species).addIndex(1);
        float scalar = 0.25f;
        for (int i = 0; i < array.length; i++) {
            if (ELEMENT.getAndSet(array, i, next) != expected) {
                throw new AssertionError("Incorrect exchange at index " + i);
            }
            lanes = lanes.add(i);
            scalar += i & 1;
        }
        if (scalar != 0.25f + array.length / 2) {
            throw new AssertionError("Incorrect scalar float: " + scalar);
        }
        int sum = array.length * (array.length - 1) / 2;
        int[] result = lanes.toArray();
        for (int i = 0; i < result.length; i++) {
            if (result[i] != sum + i) {
                throw new AssertionError("Incorrect vector lane " + i);
            }
        }
    }

    public static void main(String[] args) {
        WhiteBox wb = WhiteBox.getWhiteBox();
        Object expected = new Object();
        Object[] array = new Object[8192];
        Arrays.fill(array, expected);
        wb.fullGC();
        Object next = new Object();
        WeakReference<Object> ref = new WeakReference<>(next);

        for (int pass = 0; pass < 4; pass++) {
            for (int i = 0; i < array.length; i++) {
                update(array, i, expected, ref, 0.5);
            }
            exchangeAll(array, expected, next);
            exchangeAll(array, next, expected);
        }

        wb.concurrentGCAcquireControl();
        try {
            wb.concurrentGCRunTo(wb.AFTER_MARKING_STARTED);
            double sum = 0.5;
            for (int i = 0; i < array.length; i++) {
                sum = update(array, i, expected, ref, sum);
            }
            if (sum != 0.5 + array.length * (array.length - 1) / 2) {
                throw new AssertionError("Incorrect floating-point result: " + sum);
            }
            exchangeAll(array, expected, next);
            wb.concurrentGCRunToIdle();
        } finally {
            wb.concurrentGCReleaseControl();
        }
        Reference.reachabilityFence(next);
    }
}
