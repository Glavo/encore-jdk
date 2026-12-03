# Copyright (c) 2026, Glavo. All rights reserved.
# DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
#
# This code is free software; you can redistribute it and/or modify it
# under the terms of the GNU General Public License version 2 only, as
# published by the Free Software Foundation.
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

"""Read machine type, loader versions, imports and exports from a PE image."""

from struct import unpack_from


class PE:
    def __init__(self, data):
        self.data = data
        pe_offset = self.u32(60)
        if data[:2] != b"MZ" or data[pe_offset:pe_offset + 4] != b"PE\0\0":
            raise ValueError("Missing PE signature")
        coff = pe_offset + 4
        self.machine = self.u16(coff)
        optional = coff + 20
        magic = self.u16(optional)
        if magic not in (0x10b, 0x20b):
            raise ValueError(f"Unknown PE optional header magic {magic:#x}")
        self.pe32 = magic == 0x10b
        self.word_size = 4 if self.pe32 else 8
        self.image_base = self.pointer(optional + (28 if self.pe32 else 24))
        self.os_version = unpack_from("<HH", data, optional + 40)
        self.subsystem_version = unpack_from("<HH", data, optional + 48)
        self.headers_size = self.u32(optional + 60)
        self.subsystem = self.u16(optional + 68)
        self.directories = optional + (96 if self.pe32 else 112)
        self.directory_count = self.u32(self.directories - 4)

        first_section = optional + self.u16(coff + 16)
        self.sections = []
        for index in range(self.u16(coff + 2)):
            section = first_section + index * 40
            address, size, offset = unpack_from("<III", data, section + 12)
            self.sections.append((address, size, offset))

    def u16(self, offset):
        return unpack_from("<H", self.data, offset)[0]

    def u32(self, offset):
        return unpack_from("<I", self.data, offset)[0]

    def pointer(self, offset):
        return unpack_from("<I" if self.pe32 else "<Q", self.data, offset)[0]

    def offset(self, rva):
        if 0 < rva < min(self.headers_size, len(self.data)):
            return rva
        for base, size, start in self.sections:
            if base <= rva < base + size:
                offset = start + rva - base
                if offset < len(self.data):
                    return offset
        raise ValueError(f"Invalid PE RVA {rva:#x}")

    def string(self, rva):
        start = self.offset(rva)
        end = self.data.index(b"\0", start)
        return self.data[start:end].decode("ascii")

    def directory(self, index):
        if index >= self.directory_count:
            return 0, 0
        return unpack_from("<II", self.data, self.directories + index * 8)

    def imports(self, delay=False):
        rva, _ = self.directory(13 if delay else 1)
        if not rva:
            return
        entry = self.offset(rva)
        while True:
            name = self.u32(entry + (4 if delay else 12))
            if not name:
                return
            base = 0
            if delay:
                attributes = self.u32(entry)
                if attributes == 0 and self.pe32:
                    base = self.image_base
                elif attributes != 1:
                    raise ValueError(f"Unsupported delay import attributes {attributes:#x}")
                table = self.u32(entry + 16)
                entry += 32
            else:
                table = self.u32(entry) or self.u32(entry + 16)
                entry += 20
            dll = self.string(name - base).lower()
            offset = self.offset(table - base)
            ordinal_flag = 1 << (self.word_size * 8 - 1)
            while (value := self.pointer(offset)):
                if value & ordinal_flag:
                    yield dll, f"#{value & 0xffff}"
                else:
                    yield dll, self.string(value - base + 2)
                offset += self.word_size

    def exports(self):
        rva, size = self.directory(0)
        if not rva:
            return {}
        export_directory = self.offset(rva)
        base, num_functions, num_names, functions, names, ordinals = unpack_from(
            "<6I", self.data, export_directory + 16)
        exports = {}
        if num_functions:
            table = self.offset(functions)
            for index in range(num_functions):
                target = self.u32(table + 4 * index)
                if target:
                    forward = self.string(target) if rva <= target < rva + size else None
                    exports[f"#{base + index}"] = forward
        if num_names:
            name_table = self.offset(names)
            ordinal_table = self.offset(ordinals)
            for index in range(num_names):
                name = self.string(self.u32(name_table + 4 * index))
                ordinal = f"#{base + self.u16(ordinal_table + 2 * index)}"
                if ordinal not in exports:
                    raise ValueError(f"Export {name} refers to missing ordinal {ordinal}")
                exports[name] = exports[ordinal]
        return exports
