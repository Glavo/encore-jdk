/*
 * Copyright (c) 2018, Red Hat, Inc. All rights reserved.
 * Copyright Amazon.com Inc. or its affiliates. All Rights Reserved.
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
 *
 */

/*
 * @test id=default
 * @requires vm.gc.Shenandoah
 *
 * @run main/othervm -XX:+UnlockExperimentalVMOptions -XX:+UseShenandoahGC -XX:TieredStopAtLevel=0 -Xmx16m TestArrayCopyCheckCast
 */

/*
 * @test id=generational
 * @requires vm.gc.Shenandoah
 *
 * @run main/othervm -XX:+UnlockExperimentalVMOptions -XX:+UseShenandoahGC -XX:ShenandoahGCMode=generational -XX:TieredStopAtLevel=0 -Xmx16m TestArrayCopyCheckCast
 */

/*
 * @test id=generational-c1
 * @requires vm.gc.Shenandoah & vm.compiler1.enabled
 * @run main/othervm -XX:+UseShenandoahGC -XX:ShenandoahGCMode=generational -XX:TieredStopAtLevel=1 -Xcomp
 *                   -XX:CompileCommand=compileonly,TestArrayCopyCheckCast::copy -Xmx16m TestArrayCopyCheckCast
 */
public class TestArrayCopyCheckCast {

    static class Foo {}
    static class Bar {}

    private static void copy(Object[] src, Foo[] dst) {
        System.arraycopy(src, 0, dst, 0, src.length);
    }

    private static void checkFailedCopy(Object[] src, Foo[] expected) {
        Foo[] dst = new Foo[src.length];
        try {
            copy(src, dst);
            throw new AssertionError("Expected ArrayStoreException");
        } catch (ArrayStoreException ex) {
            if (!java.util.Arrays.equals(dst, expected)) {
                throw new AssertionError("Incorrect partially copied array");
            }
        }
    }

    public static void main(String[] args) {
        Foo value = new Foo();
        checkFailedCopy(new Object[] {new Bar()}, new Foo[] {null});
        checkFailedCopy(new Object[] {value, new Bar(), value}, new Foo[] {value, null, null});

        Foo[] dst = new Foo[1];
        copy(new Object[] {value}, dst);
        if (dst[0] != value) {
            throw new AssertionError("Incorrect checked arraycopy");
        }
    }

}
