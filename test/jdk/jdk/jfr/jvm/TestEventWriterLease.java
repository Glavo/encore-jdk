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

import java.nio.file.Path;

import jdk.jfr.Event;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import jdk.test.lib.Asserts;

/*
 * @test
 * @summary Verify that a C2-compiled event writer returns its large buffer and continues recording
 * @requires vm.hasJFR & vm.compiler2.enabled
 * @library /test/lib
 * @run main/othervm -Xcomp -XX:-TieredCompilation
 *      -XX:CompileCommand=compileonly,jdk.jfr.internal.event.EventWriter::endEvent
 *      -XX:FlightRecorderOptions=threadbuffersize=4k jdk.jfr.jvm.TestEventWriterLease
 */
public class TestEventWriterLease {
    static class Payload extends Event {
        int sequence;
        String text;
    }

    public static void main(String[] args) throws Exception {
        // Larger than the string pool limit, so every copy is written into a leased buffer.
        String large = "x".repeat(256 * 1024);
        String[] messages = {"start", large, "after first lease", large, "after second lease"};
        Path file = Path.of("lease.jfr");
        try (Recording recording = new Recording()) {
            recording.enable(Payload.class).withoutStackTrace();
            recording.start();
            for (int i = 0; i < messages.length; i++) {
                Payload event = new Payload();
                event.sequence = i;
                event.text = messages[i];
                event.commit();
            }
            recording.stop();
            recording.dump(file);
        }
        var events = RecordingFile.readAllEvents(file).stream()
                                  .filter(e -> e.getEventType().getName().equals(Payload.class.getName()))
                                  .toList();
        Asserts.assertEquals(events.size(), messages.length);
        boolean[] seen = new boolean[messages.length];
        for (var event : events) {
            int sequence = event.getInt("sequence");
            Asserts.assertFalse(seen[sequence], "Duplicate event " + sequence);
            Asserts.assertTrue(messages[sequence].equals(event.getString("text")), "Unexpected payload for event " + sequence);
            seen[sequence] = true;
        }
    }
}
