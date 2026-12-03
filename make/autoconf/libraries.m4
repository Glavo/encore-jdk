#
# Copyright (c) 2011, 2025, Oracle and/or its affiliates. All rights reserved.
# DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
#
# This code is free software; you can redistribute it and/or modify it
# under the terms of the GNU General Public License version 2 only, as
# published by the Free Software Foundation.  Oracle designates this
# particular file as subject to the "Classpath" exception as provided
# by Oracle in the LICENSE file that accompanied this code.
#
# This code is distributed in the hope that it will be useful, but WITHOUT
# ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
# FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
# version 2 for more details (a copy is included in the LICENSE file that
# accompanied this code).
#
# You should have received a copy of the GNU General Public License version
# 2 along with this work; if not, write to the Free Software Foundation,
# Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
#
# Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
# or visit www.oracle.com if you need additional information or have any
# questions.
#

# Major library component reside in separate files.
m4_include([lib-alsa.m4])
m4_include([lib-bundled.m4])
m4_include([lib-cups.m4])
m4_include([lib-ffi.m4])
m4_include([lib-fontconfig.m4])
m4_include([lib-freetype.m4])
m4_include([lib-hsdis.m4])
m4_include([lib-std.m4])
m4_include([lib-x11.m4])

m4_include([lib-tests.m4])

################################################################################
# Determine which libraries are needed for this configuration
################################################################################
AC_DEFUN_ONCE([LIB_DETERMINE_DEPENDENCIES],
[
  # Check if X11 is needed
  if test "x$OPENJDK_TARGET_OS" = xwindows ||
     test "x$OPENJDK_TARGET_OS" = xmacosx ||
     test "x$ENABLE_HEADLESS_ONLY" = xtrue; then
    NEEDS_LIB_X11=false
  else
    # All other instances need X11 for libawt.
    NEEDS_LIB_X11=true
  fi

  # Check if fontconfig is needed
  if test "x$OPENJDK_TARGET_OS" = xwindows || test "x$OPENJDK_TARGET_OS" = xmacosx; then
    # No fontconfig support on windows or macosx
    NEEDS_LIB_FONTCONFIG=false
  else
    # All other instances need fontconfig, even if building headless only,
    # libawt still needs fontconfig headers.
    NEEDS_LIB_FONTCONFIG=true
  fi

  # Check if cups is needed
  if test "x$OPENJDK_TARGET_OS" = xwindows; then
    # Windows have a separate print system
    NEEDS_LIB_CUPS=false
  else
    NEEDS_LIB_CUPS=true
  fi

  # A custom hook may have set this already
  if test "x$NEEDS_LIB_FREETYPE" = "x"; then
    NEEDS_LIB_FREETYPE=true
  fi

  # Check if alsa is needed
  if test "x$OPENJDK_TARGET_OS" = xlinux; then
    NEEDS_LIB_ALSA=true
  else
    NEEDS_LIB_ALSA=false
  fi

  # Check if ffi is needed
  if HOTSPOT_CHECK_JVM_VARIANT(zero) || test "x$ENABLE_FALLBACK_LINKER" = "xtrue"; then
    NEEDS_LIB_FFI=true
  else
    NEEDS_LIB_FFI=false
  fi
])

################################################################################
# Setup BASIC_JVM_LIBS that can be different depending on build/target platform
################################################################################
AC_DEFUN([LIB_SETUP_JVM_LIBS],
[
  # Atomic library
  # 32-bit platforms needs fallback library for 8-byte atomic ops on Zero
  if HOTSPOT_CHECK_JVM_VARIANT(zero); then
    if test "x$OPENJDK_$1_OS" = xlinux &&
        test "x$OPENJDK_TARGET_CPU_BITS" = "x32"; then
      BASIC_JVM_LIBS_$1="$BASIC_JVM_LIBS_$1 -latomic"
    fi
  fi
])

################################################################################
# Parse library options, and setup needed libraries
################################################################################
AC_DEFUN_ONCE([LIB_SETUP_LIBRARIES],
[
  LIB_SETUP_STD_LIBS

  LIB_SETUP_ALSA
  LIB_SETUP_BUNDLED_LIBS
  LIB_SETUP_CUPS
  LIB_SETUP_FONTCONFIG
  LIB_SETUP_FREETYPE
  LIB_SETUP_HSDIS
  LIB_SETUP_LIBFFI
  LIB_SETUP_MISC_LIBS
  LIB_SETUP_X11
  LIB_SETUP_YY_THUNKS
  LIB_SETUP_VC_LTL

  LIB_TESTS_SETUP_GTEST

  # Math library
  BASIC_JVM_LIBS="$LIBM"

  # Dynamic loading library
  if test "x$OPENJDK_TARGET_OS" = xlinux || test "x$OPENJDK_TARGET_OS" = xaix; then
    BASIC_JVM_LIBS="$BASIC_JVM_LIBS $LIBDL"
  fi

  # Threading library
  if test "x$OPENJDK_TARGET_OS" = xlinux || test "x$OPENJDK_TARGET_OS" = xaix; then
    BASIC_JVM_LIBS="$BASIC_JVM_LIBS $LIBPTHREAD"
  fi

  # librt - for timers (timer_* functions)
  if test "x$OPENJDK_TARGET_OS" = xlinux; then
    BASIC_JVM_LIBS="$BASIC_JVM_LIBS -lrt"
  fi

  # perfstat lib
  if test "x$OPENJDK_TARGET_OS" = xaix; then
    BASIC_JVM_LIBS="$BASIC_JVM_LIBS -lperfstat"
  fi

  if test "x$OPENJDK_TARGET_OS" = xwindows; then
    BASIC_JVM_LIBS="$BASIC_JVM_LIBS kernel32.lib user32.lib gdi32.lib winspool.lib \
        comdlg32.lib advapi32.lib shell32.lib ole32.lib oleaut32.lib powrprof.lib uuid.lib \
        ws2_32.lib winmm.lib version.lib psapi.lib"
  fi
  LIB_SETUP_JVM_LIBS(BUILD)
  LIB_SETUP_JVM_LIBS(TARGET)

  JVM_LIBS="$BASIC_JVM_LIBS $BASIC_JVM_LIBS_TARGET"
  OPENJDK_BUILD_JDKLIB_LIBS=""
  OPENJDK_BUILD_JVM_LIBS="$BASIC_JVM_LIBS $BASIC_JVM_LIBS_BUILD"

  AC_SUBST(JVM_LIBS)
  AC_SUBST(OPENJDK_BUILD_JDKLIB_LIBS)
  AC_SUBST(OPENJDK_BUILD_JVM_LIBS)
])

################################################################################
# Optional Windows XP import thunks for the launcher and runtime.
################################################################################
AC_DEFUN_ONCE([LIB_SETUP_YY_THUNKS],
[
  AC_ARG_WITH(yy-thunks, [AS_HELP_STRING([--with-yy-thunks=<path>],
      [use the YY-Thunks 1.2.3 Objs ZIP or its extracted root directory
      for the Windows x86 or x64 launcher and runtime @<:@disabled@:>@])])

  YY_THUNKS_OBJ=
  if test -n "$with_yy_thunks" && test "x$with_yy_thunks" != xno; then
    case "$OPENJDK_TARGET_OS:$OPENJDK_TARGET_CPU:$TOOLCHAIN_TYPE" in
      windows:x86:microsoft)
        yy_thunks_arch=x86
        yy_thunks_obj_sha=5a099db07a08c50380c24407e7481376230d737fdc818766b68a3b119de9877b
        ;;
      windows:x86_64:microsoft)
        yy_thunks_arch=x64
        yy_thunks_obj_sha=cee5640889310990f28520147dc895a559d7c3b1caacd3473047db71ed766ab5
        ;;
      *)
        AC_MSG_ERROR([--with-yy-thunks requires a Windows x86 or x64 target with the Microsoft toolchain])
        ;;
    esac
    if test "x$with_yy_thunks" = xyes; then
      AC_MSG_ERROR([--with-yy-thunks requires the Objs ZIP or its extracted root directory])
    fi
    yy_thunks_package="$with_yy_thunks"
    UTIL_FIXUP_PATH([yy_thunks_package])
    UTIL_REQUIRE_PROGS(SHA256SUM, sha256sum)
    yy_thunks_member=objs/$yy_thunks_arch/YY_Thunks_for_WinXP.obj
    yy_thunks_zip_sha=4dc68ec8784e0afed7284e4393aec672873608161c3a5ae52faf618875d95b81
    AC_MSG_CHECKING([for the YY-Thunks 1.2.3 $yy_thunks_arch Windows XP object])
    if test -d "$yy_thunks_package"; then
      YY_THUNKS_OBJ="$yy_thunks_package/$yy_thunks_member"
      if ! $ECHO "$yy_thunks_obj_sha  $YY_THUNKS_OBJ" | $SHA256SUM -c --status; then
        AC_MSG_ERROR([Expected the YY-Thunks 1.2.3 object at $YY_THUNKS_OBJ])
      fi
    else
      if ! test -f "$yy_thunks_package" || \
          ! $ECHO "$yy_thunks_zip_sha  $yy_thunks_package" | $SHA256SUM -c --status; then
        AC_MSG_ERROR([Expected the official YY-Thunks 1.2.3 Objs ZIP or its extracted root directory])
      fi
      YY_THUNKS_OBJ="$CONFIGURESUPPORT_OUTPUTDIR/YY_Thunks_for_WinXP.obj"
      if ! test -f "$YY_THUNKS_OBJ" || \
          ! $ECHO "$yy_thunks_obj_sha  $YY_THUNKS_OBJ" | $SHA256SUM -c --status; then
        yy_thunks_tmp=$($MKTEMP "$YY_THUNKS_OBJ.XXXXXXXX") || AC_MSG_ERROR([Cannot create temporary YY-Thunks object])
        if ! $UNZIP -p "$yy_thunks_package" "$yy_thunks_member" > "$yy_thunks_tmp" || \
            ! $ECHO "$yy_thunks_obj_sha  $yy_thunks_tmp" | $SHA256SUM -c --status || \
            ! $MV "$yy_thunks_tmp" "$YY_THUNKS_OBJ"; then
          $RM -f "$yy_thunks_tmp"
          AC_MSG_ERROR([Cannot extract and verify $yy_thunks_member from $yy_thunks_package])
        fi
      fi
    fi
    AC_MSG_RESULT([$YY_THUNKS_OBJ])
  fi
  AC_SUBST(YY_THUNKS_OBJ)
])

################################################################################
# Optional VC-LTL runtime for Windows XP builds using YY-Thunks.
################################################################################
AC_DEFUN_ONCE([LIB_SETUP_VC_LTL],
[
  AC_ARG_WITH(vc-ltl, [AS_HELP_STRING([--with-vc-ltl=<dir>],
      [use the extracted VC-LTL 5 binary package for the Windows XP launcher
      and runtime (requires --with-yy-thunks) @<:@disabled@:>@])])

  VC_LTL_INCLUDES=
  VC_LTL_LIB=
  if test -n "$with_vc_ltl" && test "x$with_vc_ltl" != xno; then
    if test "x$with_vc_ltl" = xyes; then
      AC_MSG_ERROR([--with-vc-ltl requires the extracted VC-LTL 5 binary package directory])
    fi
    if test -z "$YY_THUNKS_OBJ"; then
      AC_MSG_ERROR([--with-vc-ltl requires --with-yy-thunks for Windows XP])
    fi
    vc_ltl_root="$with_vc_ltl"
    UTIL_FIXUP_PATH([vc_ltl_root])
    if test "x$OPENJDK_TARGET_CPU" = xx86; then
      vc_ltl_platform=5.1.2600.0
      vc_ltl_arch=Win32
    else
      vc_ltl_platform=5.2.3790.0
      vc_ltl_arch=x64
    fi
    AC_MSG_CHECKING([for VC-LTL 5 for $vc_ltl_platform/$vc_ltl_arch])
    vc_ltl_common="$vc_ltl_root/TargetPlatform/header"
    vc_ltl_target="$vc_ltl_root/TargetPlatform/$vc_ltl_platform"
    VC_LTL_INCLUDES="$vc_ltl_common $vc_ltl_target/header"
    VC_LTL_LIB="$vc_ltl_target/lib/$vc_ltl_arch"
    for vc_ltl_file in "$vc_ltl_common/corecrt.h" "$vc_ltl_target/header/vcruntime.h" \
        "$VC_LTL_LIB/libucrt.lib" "$VC_LTL_LIB/libvcruntime.lib"; do
      if test ! -f "$vc_ltl_file"; then
        AC_MSG_ERROR([Expected the VC-LTL 5 binary package file $vc_ltl_file])
      fi
    done
    AC_MSG_RESULT([$VC_LTL_LIB])
  fi
  AC_SUBST(VC_LTL_INCLUDES)
  AC_SUBST(VC_LTL_LIB)
])

################################################################################
# Setup various libraries, typically small system libraries
################################################################################
AC_DEFUN_ONCE([LIB_SETUP_MISC_LIBS],
[
  # Setup libm (the maths library)
  if test "x$OPENJDK_TARGET_OS" != "xwindows"; then
    AC_CHECK_LIB(m, cos, [], [
        AC_MSG_NOTICE([Maths library was not found])
    ])
    LIBM="-lm"
  else
    LIBM=""
  fi
  AC_SUBST(LIBM)

  # Setup libdl (for dynamic library loading)
  save_LIBS="$LIBS"
  LIBS=""
  AC_CHECK_LIB(dl, dlopen)
  LIBDL="$LIBS"
  AC_SUBST(LIBDL)
  LIBS="$save_LIBS"

  # Setup posix pthread support
  if test "x$OPENJDK_TARGET_OS" != "xwindows"; then
    LIBPTHREAD="-lpthread"
  else
    LIBPTHREAD=""
  fi
  AC_SUBST(LIBPTHREAD)

  # Setup libiconv flags and library
  if test "x$OPENJDK_TARGET_OS" == "xaix" || test "x$OPENJDK_TARGET_OS" == "xmacosx"; then
    ICONV_CFLAGS=
    ICONV_LDFLAGS=
    ICONV_LIBS=-liconv
  else
    ICONV_CFLAGS=
    ICONV_LDFLAGS=
    ICONV_LIBS=
  fi
  AC_SUBST(ICONV_CFLAGS)
  AC_SUBST(ICONV_LDFLAGS)
  AC_SUBST(ICONV_LIBS)

  # Control if libzip can use mmap. Available for purposes of overriding.
  LIBZIP_CAN_USE_MMAP=true
  AC_SUBST(LIBZIP_CAN_USE_MMAP)
])
