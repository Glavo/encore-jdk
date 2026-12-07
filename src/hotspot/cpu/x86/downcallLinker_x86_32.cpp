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
#include "code/codeBlob.hpp"
#include "logging/logStream.hpp"
#include "memory/resourceArea.hpp"
#include "prims/foreignGlobals.inline.hpp"
#include "prims/downcallLinker.hpp"
#include "runtime/globals.hpp"
#include "runtime/sharedRuntime.hpp"
#include "utilities/formatBuffer.hpp"

#define __ _masm->

static const int native_invoker_code_base_size = 512;
static const int native_invoker_size_per_arg = 32;

RuntimeStub* DowncallLinker::make_downcall_stub(BasicType* signature,
                                                int num_args,
                                                BasicType ret_bt,
                                                const ABIDescriptor& abi,
                                                const GrowableArray<VMStorage>& input_registers,
                                                const GrowableArray<VMStorage>& output_registers,
                                                bool needs_return_buffer,
                                                int captured_state_mask,
                                                bool needs_transition) {
  int code_size = native_invoker_code_base_size + (num_args * native_invoker_size_per_arg);
  int locs_size = 1; // can not be zero
  CodeBuffer code("nep_invoker_blob", code_size, locs_size);
  if (code.blob() == nullptr) {
    return nullptr;
  }
  StubGenerator g(&code, signature, num_args, ret_bt, abi,
                  input_registers, output_registers,
                  needs_return_buffer, captured_state_mask,
                  needs_transition);
  g.generate();
  code.log_section_sizes("nep_invoker_blob");

  bool caller_must_gc_arguments = false;
  bool alloc_fail_is_fatal = false;
  RuntimeStub* stub =
    RuntimeStub::new_runtime_stub("nep_invoker_blob",
                                  &code,
                                  g.frame_complete(),
                                  g.framesize(),
                                  g.oop_maps(),
                                  caller_must_gc_arguments,
                                  alloc_fail_is_fatal);
  if (stub == nullptr) {
    return nullptr;
  }

#ifndef PRODUCT
  LogTarget(Trace, foreign, downcall) lt;
  if (lt.is_enabled()) {
    LogStream ls(lt);
    stub->print_on(&ls);
  }
#endif

  return stub;
}


// All cdecl arguments go to the outgoing stack, so the shuffle never
// overwrites a Java argument register or an incoming stack slot.
void DowncallLinker::StubGenerator::generate() {
  assert(!_needs_return_buffer, "IA-32 results fit in one Java carrier");
  VMRegPair* regs = NEW_RESOURCE_ARRAY(VMRegPair, _num_args);
  SharedRuntime::java_calling_convention(_signature, regs, _num_args);
  int outgoing = MAX2(8, ForeignGlobals::compute_out_arg_bytes(_input_registers));
  int target = outgoing;
  int state = target + wordSize;
  int result = state + wordSize;
  int frame_bytes = align_up(result + 8 + 2 * wordSize, StackAlignmentInBytes);
  int locals = frame_bytes - 2 * wordSize;
  _frame_size_slots = frame_bytes / VMRegImpl::stack_slot_size;
  _oop_maps = _needs_transition ? new OopMapSet() : nullptr;
  address start = __ pc();
  __ enter();
  __ subptr(rsp, locals);
  _frame_complete = __ pc() - start;
  auto incoming = [](VMReg reg) {
    return Address(rbp, 2 * wordSize + reg->reg2stack() * VMRegImpl::stack_slot_size);
  };
  for (int i = 0, index = 0; i < _num_args; ++i) {
    BasicType bt = _signature[i];
    if (bt == T_VOID) continue;
    VMStorage slot = _input_registers.at(index++);
    int off = slot.is_stack() ? slot.offset()
        : slot.index() == StubLocations::TARGET_ADDRESS ? target : state;
    Address dst(rsp, off);
    VMReg src = regs[i].first();
    if (bt == T_OBJECT) {
      assert(!_needs_transition && _signature[i + 1] == T_LONG, "expected critical address pair");
      if (src->is_Register()) __ movptr(rax, src->as_Register());
      else __ movptr(rax, incoming(src));
      __ addptr(rax, incoming(regs[++i].first()));
      __ movptr(dst, rax);
    } else if (src->is_XMMRegister()) {
      if (bt == T_FLOAT) __ movflt(dst, src->as_XMMRegister());
      else __ movdbl(dst, src->as_XMMRegister());
    } else if (src->is_Register()) {
      __ movptr(dst, src->as_Register());
    } else {
      __ movptr(rax, incoming(src));
      __ movptr(dst, rax);
      if (slot.is_stack() && slot.stack_size() == 8) {
        __ movptr(rax, incoming(regs[i].second()));
        __ movptr(Address(rsp, off + wordSize), rax);
      }
    }
  }

  if (_needs_transition) {
    __ get_thread(rdi);
    address pc = __ pc();
    __ set_last_Java_frame(rdi, rsp, rbp, pc, noreg);
    _oop_maps->add_gc_map(pc - start, new OopMap(_frame_size_slots, 0));
    __ movl(Address(rdi, JavaThread::thread_state_offset()), _thread_in_native);
  }
  __ call(Address(rsp, target));
  // Win32 stdcall pops its arguments, and i386 System V may pop a hidden result pointer.
  __ lea(rsp, Address(rbp, -locals));
  Address lo(rsp, result);
  Address hi(rsp, result + wordSize);
  switch (_ret_bt) {
    case T_FLOAT:  __ fstp_s(lo); break;
    case T_DOUBLE: __ fstp_d(lo); break;
    case T_VOID: break;
    default:
      __ movl(lo, rax);
      if (_ret_bt == T_LONG) {
        // A native pointer occupies EAX, while a Java long occupies EDX:EAX.
        if (_output_registers.at(0).segment_mask() == REG64_MASK) {
          __ movl(hi, rdx);
        } else {
          __ movl(hi, 0);
        }
      }
  }
  if (_captured_state_mask != 0) {
    __ movptr(rax, Address(rsp, state));
    __ movptr(Address(rsp, 0), rax);
    __ movl(Address(rsp, wordSize), _captured_state_mask);
    __ call(RuntimeAddress(CAST_FROM_FN_PTR(address, DowncallLinker::capture_state)));
#ifdef _WIN32
    // capture_state is JNICALL and pops its two arguments on Win32.
    __ subptr(rsp, 2 * wordSize);
#endif
  }
  if (_needs_transition) {
    __ restore_cpu_control_state_after_jni(rax);
    __ movl(Address(rdi, JavaThread::thread_state_offset()), _thread_in_native_trans);
    if (!UseSystemMemoryBarrier) __ membar(Assembler::StoreLoad);
    Label slow, resume, done;
    __ safepoint_poll(slow, rdi, true, false);
    __ cmpl(Address(rdi, JavaThread::suspend_flags_offset()), 0);
    __ jcc(Assembler::equal, resume);
    __ bind(slow);
    __ movptr(Address(rsp, 0), rdi);
    __ call(RuntimeAddress(CAST_FROM_FN_PTR(address, JavaThread::check_special_condition_for_native_trans)));
    __ bind(resume);
    __ movl(Address(rdi, JavaThread::thread_state_offset()), _thread_in_Java);
    __ cmpl(Address(rdi, JavaThread::stack_guard_state_offset()), StackOverflow::stack_guard_yellow_reserved_disabled);
    __ jcc(Assembler::notEqual, done);
    __ call(RuntimeAddress(CAST_FROM_FN_PTR(address, SharedRuntime::reguard_yellow_pages)));
    __ bind(done);
    __ reset_last_Java_frame(rdi, true);
  }
  switch (_ret_bt) {
    case T_FLOAT:
      if (UseSSE >= 1) __ movflt(xmm0, lo);
      else __ fld_s(lo);
      break;
    case T_DOUBLE:
      if (UseSSE >= 2) __ movdbl(xmm0, lo);
      else __ fld_d(lo);
      break;
    case T_VOID:   break;
    default:
      __ movl(rax, lo);
      if (_ret_bt == T_LONG) __ movl(rdx, hi);
  }
  __ leave();
  __ ret(0);
  _masm->flush();
}

void DowncallLinker::StubGenerator::pd_add_offset_to_oop(VMStorage, VMStorage, VMStorage, VMStorage) const {
  ShouldNotReachHere(); // Address pairs are combined while copying stack arguments.
}
