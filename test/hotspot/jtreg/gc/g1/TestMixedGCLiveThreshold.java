/*
 * Copyright (c) 2021, 2024, Oracle and/or its affiliates. All rights reserved.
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

package gc.g1;

/*
 * @test id=0percent
 * @summary Test G1MixedGCLiveThresholdPercent=0. Fill up a region to at least 33 percent,
 * the region should not be selected for mixed GC cycle.
 * @requires vm.gc.G1
 * @requires test.thread.factory != "Virtual"
 * @library /test/lib
 * @build jdk.test.whitebox.WhiteBox
 * @run driver jdk.test.lib.helpers.ClassFileInstaller jdk.test.whitebox.WhiteBox
 * @run driver gc.g1.TestMixedGCLiveThreshold 0 false
 */

/*
 * @test id=25percent
 * @summary Test G1MixedGCLiveThresholdPercent=25. Fill up a region to at least 33 percent,
 * the region should not be selected for mixed GC cycle.
 * @requires vm.gc.G1
 * @requires test.thread.factory != "Virtual"
 * @library /test/lib
 * @build jdk.test.whitebox.WhiteBox
 * @run driver jdk.test.lib.helpers.ClassFileInstaller jdk.test.whitebox.WhiteBox
 * @run driver gc.g1.TestMixedGCLiveThreshold 25 false
 */

/*
 * @test id=100percent
 * @summary Test G1MixedGCLiveThresholdPercent=100. Fill up a region to at least 33 percent,
 * the region should be selected for mixed GC cycle.
 * @requires vm.gc.G1
 * @requires test.thread.factory != "Virtual"
 * @library /test/lib
 * @build jdk.test.whitebox.WhiteBox
 * @run driver jdk.test.lib.helpers.ClassFileInstaller jdk.test.whitebox.WhiteBox
 * @run driver gc.g1.TestMixedGCLiveThreshold 100 true
 */

import java.util.ArrayList;
import java.util.Collections;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

import jdk.test.lib.process.OutputAnalyzer;
import jdk.test.lib.process.ProcessTools;
import jdk.test.lib.Asserts;
import jdk.test.whitebox.WhiteBox;

public class TestMixedGCLiveThreshold {
    private static final Pattern OLD_REGION = Pattern.compile(
            "###\\s+OLD\\s+0x([0-9a-fA-F]+)-0x([0-9a-fA-F]+)\\s+\\d+\\s+(\\d+)\\s+(\\w+)");

    public static void main(String[] args) throws Exception {
        int liveThresholdPercent = Integer.parseInt(args[0]);
        boolean expectRebuild = Boolean.parseBoolean(args[1]);
        testMixedGCLiveThresholdPercent(liveThresholdPercent, expectRebuild);
    }

    private static void testMixedGCLiveThresholdPercent(int liveThresholdPercent, boolean expectedRebuild) throws Exception {
        OutputAnalyzer output = testWithMixedGCLiveThresholdPercent(liveThresholdPercent);

        output.shouldHaveExitValue(0);
        // A full GC may also leave sparsely populated regions containing startup objects.
        // Check the region holding the test array immediately after marking.
        String objectAddress = output.firstMatch("Test object address: ([0-9a-f]+)", 1);
        Asserts.assertNotNull(objectAddress, "Missing test object address");
        long address = Long.parseUnsignedLong(objectAddress, 16);
        boolean postMarking = false;
        for (String line : output.stdoutAsLines()) {
            if (line.contains("### PHASE ")) {
                postMarking = line.contains("### PHASE Post-Marking");
            }
            Matcher region = OLD_REGION.matcher(line);
            if (postMarking && region.find()) {
                long start = Long.parseUnsignedLong(region.group(1), 16);
                long end = Long.parseUnsignedLong(region.group(2), 16);
                if (Long.compareUnsigned(address, start) >= 0 && Long.compareUnsigned(address, end) < 0) {
                    Asserts.assertTrue(Long.parseLong(region.group(3)) >= (end - start) / 3, line);
                    Asserts.assertEquals(region.group(4), expectedRebuild ? "UPDAT" : "UNTRA", line);
                    return;
                }
            }
        }
        output.reportDiagnosticSummary();
        throw new AssertionError("Missing post-marking region for test object at " + objectAddress);
    }

    private static OutputAnalyzer testWithMixedGCLiveThresholdPercent(int percent) throws Exception {
        ArrayList<String> basicOpts = new ArrayList<>();
        Collections.addAll(basicOpts, new String[] {
                                       "-Xbootclasspath/a:.",
                                       "-XX:+UseG1GC",
                                       "-XX:+UnlockDiagnosticVMOptions",
                                       "-XX:+UnlockExperimentalVMOptions",
                                       "-XX:+WhiteBoxAPI",
                                       // Parallel full gc can distribute live objects into different regions.
                                       "-XX:ParallelGCThreads=1",
                                       // Observe selection before any candidates can be pruned for heap waste.
                                       "-XX:G1HeapWastePercent=0",
                                       "-Xlog:gc+liveness=trace",
                                       "-Xms10M",
                                       "-Xmx10M"});

        basicOpts.add("-XX:G1MixedGCLiveThresholdPercent=" + percent);

        basicOpts.add(GCTest.class.getName());

        return ProcessTools.executeLimitedTestJava(basicOpts);
    }

    public static class GCTest {
        public static void main(String args[]) throws Exception {
            WhiteBox wb = WhiteBox.getWhiteBox();
            Object used = allocate(wb);
            long address = wb.getObjectAddress(used);
            wb.g1RunConcurrentGC();
            System.out.println("Test object address: " + Long.toHexString(address));
            System.out.println(used);
        }

        private static Object allocate(WhiteBox wb) {
            int regionSize = wb.g1RegionSize();
            Object[] objects = new Object[6];
            for (int i = 0; i < objects.length; i++) {
                objects[i] = new byte[regionSize / 3];
            }
            wb.fullGC();
            // Retain one of two arrays promoted into the same region. Its live
            // fraction after marking will be at least one third and below 100%.
            for (int i = 0; i < objects.length; i++) {
                long region = wb.getObjectAddress(objects[i]) / regionSize;
                for (int j = 0; j < i; j++) {
                    if (wb.getObjectAddress(objects[j]) / regionSize == region) {
                        return objects[i];
                    }
                }
            }
            throw new AssertionError("No pair of arrays in the same region after compaction");
        }
    }
}
