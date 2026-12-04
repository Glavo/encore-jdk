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
 * @summary A virtual thread blocked in the Windows XP selector allows another virtual thread to run
 * @requires (os.family == "windows")
 * @run main/othervm -Dos.version=5.1 -Djdk.virtualThreadScheduler.parallelism=1 WindowsSelectorBlocking
 */

import java.nio.ByteBuffer;
import java.nio.channels.Pipe;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.util.Arrays;
import java.util.concurrent.FutureTask;

public class WindowsSelectorBlocking {
    public static void main(String[] args) throws Exception {
        Pipe pipe = Pipe.open();
        try (var sink = pipe.sink(); var source = pipe.source(); var selector = Selector.open()) {
            if (!selector.getClass().getSimpleName().equals("WindowsSelectorImpl")) {
                throw new AssertionError("Unexpected selector: " + selector);
            }
            source.configureBlocking(false);
            SelectionKey key = source.register(selector, SelectionKey.OP_READ);
            var select = new FutureTask<Integer>(() -> selector.select(30_000));
            Thread reader = Thread.startVirtualThread(select);

            String selectorClass = selector.getClass().getName();
            while (Arrays.stream(reader.getStackTrace()).noneMatch(frame ->
                    selectorClass.equals(frame.getClassName()) && "doSelect".equals(frame.getMethodName()))) {
                if (select.isDone()) {
                    throw new AssertionError("Selection completed before the write: " + select.get());
                }
                Thread.sleep(10);
            }

            var write = new FutureTask<Integer>(() -> sink.write(ByteBuffer.wrap(new byte[] { 1 })));
            Thread.startVirtualThread(write);
            if (select.get() != 1 || !key.isReadable()) {
                throw new AssertionError("Selector did not report the virtual thread's write");
            }
            if (write.get() != 1) {
                throw new AssertionError("Expected one byte to be written");
            }
        }
    }
}
