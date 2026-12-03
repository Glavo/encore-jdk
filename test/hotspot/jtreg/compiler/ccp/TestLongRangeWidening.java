/*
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
 * @summary A sign-extended induction variable must retain its widening limit during CCP.
 * @requires vm.compiler2.enabled
 * @run main/othervm -Xbatch -XX:CompileCommand=compileonly,compiler.ccp.TestLongRangeWidening::inflate
 *                   compiler.ccp.TestLongRangeWidening
 */

package compiler.ccp;

public class TestLongRangeWidening {
    static void inflate(byte[] src, int srcOffset, char[] dst, int dstOffset, int len) {
        for (int i = 0; i < len; i++) {
            dst[dstOffset++] = (char)(src[srcOffset++] & 0xff);
        }
    }

    public static void main(String[] args) {
        byte[] src = new byte[256];
        char[] dst = new char[256];
        for (int i = 0; i < src.length; i++) {
            src[i] = (byte)i;
        }
        for (int i = 0; i < 30_000; i++) {
            int offset = i & 127;
            inflate(src, offset, dst, offset, 128);
            if (dst[offset + 127] != offset + 127) {
                throw new AssertionError("Incorrect unsigned byte conversion");
            }
        }
    }
}
