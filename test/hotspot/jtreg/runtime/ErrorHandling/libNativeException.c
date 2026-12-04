/*
 * Copyright (c) 2023, Oracle and/or its affiliates. All rights reserved.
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

#include <jni.h>

#include <Windows.h>

// Use an exception code that causes the Windows FAILED() macro to return true.
// Windows AArch64 uses vectored exception handling and therefore runs error
// reporting only for failed exception codes.
const DWORD EX_CODE = 0xdeadbeef;

JNIEXPORT void JNICALL Java_UncaughtNativeExceptionTest_00024Crasher_throwException(JNIEnv* env, jclass cls) {
  RaiseException(EX_CODE, EXCEPTION_NONCONTINUABLE, 0, NULL);
}

#ifdef _M_IX86
JNIEXPORT jint JNICALL Java_Win32FpuRecovery_recoveredControlWord(JNIEnv* env, jclass cls) {
  unsigned short saved;
  unsigned short changed = 0x0f7b;  // Extended precision, truncate, divide-by-zero unmasked.
  unsigned short recovered = 0;
  float zero = 0.0f;
  volatile int traps = 0;

  __asm fnstcw saved
  __try {
    __asm {
      fnclex
      fldcw changed
      fld1
      fdiv zero
      fwait
      fnstcw recovered
    }
  } __except (GetExceptionCode() == EXCEPTION_FLT_DIVIDE_BY_ZERO && ++traps > 1
              ? EXCEPTION_EXECUTE_HANDLER : EXCEPTION_CONTINUE_SEARCH) {
    // Bound the test if the VM retries with the exception still unmasked.
  }
  __asm {
    fnclex
    fstp st(0)
    fldcw saved
  }
  return recovered;
}
#endif
