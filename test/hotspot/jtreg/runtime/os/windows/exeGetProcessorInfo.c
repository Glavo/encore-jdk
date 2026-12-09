/*
 * Copyright (c) 2024, Oracle and/or its affiliates. All rights reserved.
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

#include <Windows.h>
#include <malloc.h>
#include <versionhelpers.h>
#include <stdio.h>

int main()
{
  DWORD active_processor_count = GetActiveProcessorCount(ALL_PROCESSOR_GROUPS);
  if (active_processor_count == 0) {
    printf("GetActiveProcessorCount failed with error: %x\n", GetLastError());
    return 1;
  }

  printf("IsWindowsServer: %d\n", IsWindowsServer() ? 1 : 0);

  USHORT group_count = GetActiveProcessorGroupCount();
  PUSHORT groups = calloc(group_count, sizeof(*groups));
  if (groups == NULL || !GetProcessGroupAffinity(GetCurrentProcess(), &group_count, groups)) {
    printf("GetProcessGroupAffinity failed: %lu\n", GetLastError());
    free(groups);
    return 1;
  }

  // The child JVM inherits both the job's permitted groups and the process affinity.
  // A job can restrict the CPUs even when the system has just one group.
  BOOL in_job;
  DWORD bytes = 0;
  GROUP_AFFINITY* affinity = NULL;
  if (!IsProcessInJob(GetCurrentProcess(), NULL, &in_job)) {
    free(groups);
    return 1;
  }
  if (in_job && !QueryInformationJobObject(NULL, JobObjectGroupInformationEx, NULL, 0, &bytes)
      && GetLastError() == ERROR_INSUFFICIENT_BUFFER && bytes != 0) {
    affinity = malloc(bytes);
    if (affinity == NULL || !QueryInformationJobObject(NULL, JobObjectGroupInformationEx, affinity, bytes, &bytes)) {
      free(affinity);
      free(groups);
      return 1;
    }
  }

  printf("Active processors per group: ");
  if (affinity != NULL) {
    active_processor_count = 0;
    for (DWORD i = 0; i < bytes / sizeof(*affinity); i++) {
      DWORD count = 0;
      for (KAFFINITY mask = affinity[i].Mask; mask != 0; mask &= mask - 1) {
        count++;
      }
      if (count != 0) {
        printf("%lu,", count);
        active_processor_count += count;
      }
    }
  } else if (group_count == 1) {
    DWORD_PTR mask, system_mask;
    if (!GetProcessAffinityMask(GetCurrentProcess(), &mask, &system_mask)) {
      free(groups);
      return 1;
    }
    active_processor_count = 0;
    for (; mask != 0; mask &= mask - 1) {
      active_processor_count++;
    }
    printf("%lu,", active_processor_count);
  } else {
    for (USHORT i = 0; i < group_count; i++) {
      printf("%lu,", GetActiveProcessorCount(groups[i]));
    }
  }
  printf("\nActive processor count across all processor groups: %lu\n", active_processor_count);
  free(affinity);
  free(groups);
  return 0;
}
