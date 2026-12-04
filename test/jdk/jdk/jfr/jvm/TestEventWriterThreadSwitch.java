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

package jdk.jfr.jvm;

import java.lang.reflect.Field;
import java.util.concurrent.Executors;

import jdk.jfr.Recording;
import jdk.jfr.internal.JVM;
import jdk.test.lib.thread.VThreadScheduler;

import static jdk.test.lib.Asserts.assertFalse;
import static jdk.test.lib.Asserts.assertSame;
import static jdk.test.lib.Asserts.assertTrue;

/*
 * @test
 * @summary Check the state of a JFR event writer shared by a virtual thread and its carrier
 * @requires vm.hasJFR & vm.continuations
 * @library /test/lib
 * @modules java.base/java.lang:+open
 *          jdk.jfr/jdk.jfr.internal
 *          jdk.jfr/jdk.jfr.internal.event:+open
 * @run main/othervm -Xint jdk.jfr.jvm.TestEventWriterThreadSwitch
 * @run main/othervm -Xcomp -XX:-TieredCompilation
 *      -XX:CompileCommand=compileonly,jdk.jfr.jvm.TestEventWriterThreadSwitch::currentWriter
 *      jdk.jfr.jvm.TestEventWriterThreadSwitch
 */
public class TestEventWriterThreadSwitch {
    private static Object currentWriter() {
        return JVM.getEventWriter();
    }

    private static boolean isPinned(Object writer, Field valid, Field pin) throws IllegalAccessException {
        assertSame(currentWriter(), writer);
        assertTrue(valid.getBoolean(writer), "Switching threads invalidated the writer");
        return pin.getBoolean(writer);
    }

    public static void main(String[] args) throws Exception {
        try (var recording = new Recording();
             var carrier = Executors.newSingleThreadExecutor();
             var virtual = Executors.newThreadPerTaskExecutor(VThreadScheduler.virtualThreadFactory(carrier))) {
            recording.start();
            Object writer = carrier.submit(() -> {
                Object existing = JVM.getEventWriter();
                return existing != null ? existing : JVM.newEventWriter();
            }).get();

            Field valid = writer.getClass().getDeclaredField("valid");
            Field pin = writer.getClass().getDeclaredField("pinVirtualThread");
            valid.setAccessible(true);
            pin.setAccessible(true);

            for (boolean checkpointed : new boolean[] { true, false }) {
                assertTrue(virtual.submit(() -> {
                    if (checkpointed) {
                        // Register this thread in the current epoch before looking up its writer.
                        JVM.getThreadId(Thread.currentThread());
                    }
                    return isPinned(writer, valid, pin);
                }).get(), "Virtual thread must be pinned while writing (checkpointed=" + checkpointed + ")");
                assertFalse(carrier.submit(() -> isPinned(writer, valid, pin)).get(),
                            "Carrier thread must not be pinned while writing");
            }
        }
    }
}
