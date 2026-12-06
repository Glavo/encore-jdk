/*
 * Copyright (c) 2026, Glavo. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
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

package jdk.encore.foreign;

import java.lang.foreign.Linker;
import jdk.internal.foreign.abi.LinkerOptions;

/**
 * Provides additional {@link Linker.Option linker options} for foreign function calls.
 *
 * @apiNote This class is an OpenJDK Encore extension to the Java SE foreign
 * function and memory API. Code that uses it requires a JDK that provides this extension.
 *
 * @since Encore JDK 25
 */
public final class ExtendedLinkerOptions {
    private ExtendedLinkerOptions() {}

    /**
     * Selects the Windows {@code __stdcall} calling convention for a downcall
     * or upcall. On 32-bit x86 the callee removes the arguments from the stack.
     * On Windows x64 and AArch64 the platform calling convention applies.
     * The linker rejects this option for other ABIs and for variadic functions
     * with an {@link IllegalArgumentException} when linking the call.
     *
     * @return the calling convention option
     */
    public static Linker.Option stdcall() {
        return LinkerOptions.Stdcall.INSTANCE;
    }
}
