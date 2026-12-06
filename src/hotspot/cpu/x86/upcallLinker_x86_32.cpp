/*
 * Copyright (c) 2020, 2025, Oracle and/or its affiliates. All rights reserved.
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

#include "asm/macroAssembler.hpp"
#include "classfile/javaClasses.hpp"
#include "code/codeBlob.hpp"
#include "code/vmreg.inline.hpp"
#include "compiler/disassembler.hpp"
#include "logging/logStream.hpp"
#include "memory/resourceArea.hpp"
#include "prims/foreignGlobals.inline.hpp"
#include "prims/upcallLinker.hpp"
#include "runtime/sharedRuntime.hpp"
#include "runtime/signature.hpp"
#include "runtime/stubRoutines.hpp"
#include "utilities/formatBuffer.hpp"
#include "utilities/globalDefinitions.hpp"

#define __ _masm->


address UpcallLinker::make_upcall_stub(jobject receiver, Symbol* signature,
                                       BasicType* out_sig_bt, int total_out_args,
                                       BasicType ret_type, jobject jabi, jobject jconv,
                                       bool needs_return_buffer, int ret_buf_size) {
  assert(!needs_return_buffer, "IA-32 results fit in one Java carrier");
  const CallRegs call_regs = ForeignGlobals::parse_call_regs(jconv);
  VMRegPair* regs = NEW_RESOURCE_ARRAY(VMRegPair, total_out_args);
  int slots = SharedRuntime::java_calling_convention(out_sig_bt, regs, total_out_args);
  int saved = align_up(MAX2(slots, 1) * wordSize, 8);
  int result = saved + 5 * wordSize;
  int frame_data_offset = align_up(result + 8, 8);
  int frame_bytes = align_up(frame_data_offset + (int)sizeof(UpcallStub::FrameData), StackAlignmentInBytes);
  CodeBuffer buffer("upcall_stub", 512 + total_out_args * 36, 1);
  if (buffer.blob() == nullptr) return nullptr;
  MacroAssembler* _masm = new MacroAssembler(&buffer);

  __ enter();
  __ andptr(rsp, -StackAlignmentInBytes);
  __ subptr(rsp, frame_bytes);
  __ movptr(Address(rsp, saved), rbx);
  __ movptr(Address(rsp, saved + wordSize), rsi);
  __ movptr(Address(rsp, saved + 2 * wordSize), rdi);
  __ fnstcw(Address(rsp, saved + 3 * wordSize));
  if (UseSSE > 0) __ stmxcsr(Address(rsp, saved + 4 * wordSize));
  __ fldcw(ExternalAddress(StubRoutines::x86::addr_fpu_cntrl_wrd_std()));
  if (UseSSE > 0) __ ldmxcsr(ExternalAddress(StubRoutines::x86::addr_mxcsr_std()), rax);
  __ lea(rax, Address(rsp, frame_data_offset));
  __ movptr(Address(rsp, 0), rax);
  __ call(RuntimeAddress(CAST_FROM_FN_PTR(address, UpcallLinker::on_entry)));
  __ movptr(rdi, rax);

  // Resolve the target before loading Java arguments, since barriers may use
  // volatile registers. The receiver occupies the first Java argument register.
  __ movptr(rcx, (intptr_t)receiver);
  __ resolve_global_jobject(rcx, rdi, rax);
  __ load_heap_oop(rbx, Address(rcx, java_lang_invoke_MethodHandle::form_offset()), rax);
  __ load_heap_oop(rbx, Address(rbx, java_lang_invoke_LambdaForm::vmentry_offset()), rax);
  __ load_heap_oop(rbx, Address(rbx, java_lang_invoke_MemberName::method_offset()), rax);
  __ access_load_at(T_ADDRESS, IN_HEAP, rbx,
                    Address(rbx, java_lang_invoke_ResolvedMethodName::vmtarget_offset()), noreg, noreg);
  __ movptr(Address(rdi, JavaThread::callee_target_offset()), rbx);

  for (int i = 1, index = 0; i < total_out_args; ++i) {
    BasicType bt = out_sig_bt[i];
    if (bt == T_VOID) continue;
    VMStorage slot = call_regs._arg_regs.at(index++);
    assert(slot.is_stack(), "cdecl arguments are on the stack");
    int in = 2 * wordSize + slot.offset();
    VMReg dst = regs[i].first();
    if (dst->is_Register()) {
      __ movptr(dst->as_Register(), Address(rbp, in));
    } else if (dst->is_XMMRegister()) {
      if (bt == T_FLOAT) __ movflt(dst->as_XMMRegister(), Address(rbp, in));
      else __ movdbl(dst->as_XMMRegister(), Address(rbp, in));
    } else {
      int out = dst->reg2stack() * VMRegImpl::stack_slot_size;
      __ movptr(rax, Address(rbp, in));
      __ movptr(Address(rsp, out), rax);
      if (bt == T_LONG || bt == T_DOUBLE) {
        if (slot.stack_size() == 8) __ movptr(rax, Address(rbp, in + wordSize));
        else __ xorptr(rax, rax); // widen a native pointer to the Java long carrier
        __ movptr(Address(rsp, out + wordSize), rax);
      }
    }
  }
  __ push_cont_fastpath();
  __ call(Address(rbx, Method::from_compiled_offset()));
  __ pop_cont_fastpath();
  Address lo(rsp, result);
  Address hi(rsp, result + wordSize);
  switch (ret_type) {
    case T_FLOAT:
      if (UseSSE >= 1) __ movflt(lo, xmm0);
      else __ fstp_s(lo);
      break;
    case T_DOUBLE:
      if (UseSSE >= 2) __ movdbl(lo, xmm0);
      else __ fstp_d(lo);
      break;
    case T_VOID: break;
    default:
      __ movptr(lo, rax);
      if (ret_type == T_LONG) __ movptr(hi, rdx);
  }
  __ lea(rax, Address(rsp, frame_data_offset));
  __ movptr(Address(rsp, 0), rax);
  __ call(RuntimeAddress(CAST_FROM_FN_PTR(address, UpcallLinker::on_exit)));
  __ fldcw(Address(rsp, saved + 3 * wordSize));
  if (UseSSE > 0) __ ldmxcsr(Address(rsp, saved + 4 * wordSize));
  __ movptr(rdi, Address(rsp, saved + 2 * wordSize));
  __ movptr(rsi, Address(rsp, saved + wordSize));
  __ movptr(rbx, Address(rsp, saved));
  switch (ret_type) {
    case T_FLOAT: __ fld_s(lo); break;
    case T_DOUBLE: __ fld_d(lo); break;
    case T_VOID: break;
    default:
      __ movptr(rax, lo);
      if (ret_type == T_LONG) __ movptr(rdx, hi);
  }
  // Mirrors X86Architecture.SYSV_SRET_MASK. Only the hidden result slot is callee-popped.
  constexpr uint16_t sysv_sret_mask = 0x17;
  const bool pop_sret = ret_type == T_LONG && call_regs._ret_regs.at(0).segment_mask() == sysv_sret_mask;
  __ leave();
  __ ret(pop_sret ? wordSize : 0);
  _masm->flush();
  UpcallStub* blob = UpcallStub::create("upcall_stub", &buffer, receiver, in_ByteSize(frame_data_offset));
  return blob == nullptr ? nullptr : blob->code_begin();
}
