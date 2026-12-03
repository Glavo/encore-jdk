/*
 * Copyright (c) 2023, Intel Corporation. All rights reserved.
 * Intel Math Library (LIBM) Source Code
 *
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

/**
 * @test
 * @bug 8308966
 * @summary Add intrinsic for float/double modulo for x86 AVX2 and AVX512
 * @run main/othervm -Xbatch compiler.floatingpoint.FmodTest
 */

 package compiler.floatingpoint;

 import java.lang.Float;

 public class FmodTest {
   static float [] op1 = { 1.2345f, 0.0f, -0.0f, 1.0f/0.0f, -1.0f/0.0f, 0.0f/0.0f };
   static float [] op2 = { 1.2345f, 0.0f, -0.0f, 1.0f/0.0f, -1.0f/0.0f, 0.0f/0.0f };
   static float [][] res = {
      {
        0.0f,
        Float.NaN,
        Float.NaN,
        1.2345f,
        1.2345f,
        Float.NaN,
      },
      {
        0.0f,
        Float.NaN,
        Float.NaN,
        0.0f,
        0.0f,
        Float.NaN,
      },
      {
        -0.0f,
        Float.NaN,
        Float.NaN,
        -0.0f,
        -0.0f,
        Float.NaN,
      },
      {
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
      },
      {
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
      },
      {
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
        Float.NaN,
      },
   };
   static final float[][] finiteCases = {
     { 25.138839f, (float) Math.TAU, 25.138839f - 4 * (float) Math.TAU },
     { -4.0f, -2.0f, -0.0f },
     // In units of Float.MIN_VALUE, the dividend is -2^276.
     { -0x1.0p127f, 3 * Float.MIN_VALUE, -Float.MIN_VALUE },
   };

   static void check(float dividend, float divisor, float expected) {
     float result = dividend % divisor;
     if (Float.compare(result, expected) != 0) {
       throw new AssertionError(dividend + " % " + divisor + " = " + result + ", expected " + expected);
     }
   }

   public static void main(String[] args) {
     for (int i = 0; i < 100_000; i++) {
       for (int j = 0; j < op1.length; j++) {
         for (int k = 0; k < op2.length; k++) {
           check(op1[j], op2[k], res[j][k]);
         }
       }
       for (float[] testCase : finiteCases) {
         check(testCase[0], testCase[1], testCase[2]);
       }
     }
     System.out.println("Test passed.");
   }
 }
