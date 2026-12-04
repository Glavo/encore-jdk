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
 * @summary Test Windows virtual-thread socket I/O with the default and XP pollers
 * @requires (os.family == "windows")
 * @modules java.base/sun.nio.ch
 * @run main/othervm WindowsSelectPoller
 * @run main/othervm -Dos.version=5.1 WindowsSelectPoller
 * @run main/othervm -Dos.version=5.2 WindowsSelectPoller
 */

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.Selector;
import java.util.concurrent.FutureTask;
import java.util.stream.Stream;

import sun.nio.ch.Poller;

public class WindowsSelectPoller {
    public static void main(String[] args) throws Exception {
        var task = new FutureTask<Void>(() -> {
            exerciseSockets();
            return null;
        });
        Thread.startVirtualThread(task);
        task.get();
    }

    private static void exerciseSockets() throws Exception {
        var loopback = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, loopback);
             var client = new Socket()) {
            client.connect(new InetSocketAddress(loopback, listener.getLocalPort()), 30_000);
            try (var peer = listener.accept()) {
                var in = client.getInputStream();
                client.setSoTimeout(100);
                try {
                    in.read();
                    throw new AssertionError("Expected read to time out");
                } catch (SocketTimeoutException expected) { }

                // Inspect the backends only after socket I/O has initialized them.
                checkBackends();

                client.setSoTimeout(0);
                var read = new FutureTask<Integer>(() -> in.read());
                Thread.startVirtualThread(read);
                awaitReadRegistration(read);
                peer.getOutputStream().write(42);
                if (read.get() != 42) {
                    throw new AssertionError("Unexpected byte from peer");
                }

                var closed = new FutureTask<Void>(() -> {
                    try {
                        in.read();
                        throw new AssertionError("Expected read to fail on close");
                    } catch (SocketException expected) { }
                    return null;
                });
                Thread.startVirtualThread(closed);
                awaitReadRegistration(closed);
                client.close();
                closed.get();
            }
        }
        try (var bound = new Socket(); var client = new Socket()) {
            bound.bind(new InetSocketAddress(loopback, 0));
            try {
                client.connect(bound.getLocalSocketAddress(), 10_000);
                throw new AssertionError("Expected connection to be refused");
            } catch (ConnectException expected) { }
        }
    }

    private static void checkBackends() throws IOException {
        boolean xp = System.getProperty("os.version").startsWith("5.");
        String expectedSelector = xp ? "WindowsSelectorImpl" : "WEPollSelectorImpl";
        try (var selector = Selector.open()) {
            if (!selector.getClass().getSimpleName().equals(expectedSelector)) {
                throw new AssertionError("Unexpected selector: " + selector);
            }
        }
        String expectedPoller = xp ? "SelectPoller" : "WEPollPoller";
        Stream.concat(Poller.readPollers().stream(), Poller.writePollers().stream())
                .forEach(p -> {
                    if (!p.getClass().getSimpleName().equals(expectedPoller)) {
                        throw new AssertionError("Unexpected poller: " + p);
                    }
                });
    }

    private static void awaitReadRegistration(FutureTask<?> task) throws Exception {
        while (Poller.readPollers().stream().noneMatch(p -> p.registered() != 0)) {
            if (task.isDone()) {
                task.get();
                throw new AssertionError("Read completed before polling");
            }
            Thread.sleep(1);
        }
    }
}
