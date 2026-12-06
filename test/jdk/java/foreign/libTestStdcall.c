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

#include "export.h"

#ifdef _WIN32
#define STDCALL __stdcall
#else
#define STDCALL
#endif

typedef struct { int x, y, z; } Triple;
typedef Triple (STDCALL *Callback)(Triple, int);
typedef Triple (STDCALL *RoundTrip)(Triple, Callback);

static Triple STDCALL round_trip(Triple value, Callback callback) {
    for (int i = 1; i <= 32; i++) {
#if defined(_MSC_VER) && defined(_M_IX86)
        void* before;
        void* after;
        __asm mov before, esp
#endif
        value = callback(value, i);
#if defined(_MSC_VER) && defined(_M_IX86)
        __asm mov after, esp
        if (before != after) {
            Triple mismatch = { 0, 0, 0 };
            return mismatch;
        }
#endif
    }
    return value;
}

// Obtain the function pointer without depending on compiler-specific export decoration.
EXPORT RoundTrip get_round_trip(void) {
    return round_trip;
}
