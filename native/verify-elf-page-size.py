#!/usr/bin/env python3
"""Verify that ELF PT_LOAD segments support the requested Android page size."""

from __future__ import annotations

import argparse
import struct
import sys
from pathlib import Path


DEFAULT_PAGE_SIZE = 16 * 1024


class PageSizeError(RuntimeError):
    pass


def load_alignments(path: Path) -> tuple[int, ...] | None:
    with path.open("rb") as handle:
        header = handle.read(64)
        if len(header) < 4 or header[:4] != b"\x7fELF":
            return None
        if len(header) < 64 or header[4] != 2 or header[5] != 1:
            raise PageSizeError(f"{path}: expected ELF64 little-endian")
        program_offset = struct.unpack_from("<Q", header, 32)[0]
        program_entry_size = struct.unpack_from("<H", header, 54)[0]
        program_count = struct.unpack_from("<H", header, 56)[0]
        if program_entry_size < 56:
            raise PageSizeError(f"{path}: invalid program-header entry size")
        handle.seek(program_offset)
        alignments: list[int] = []
        for _ in range(program_count):
            entry = handle.read(program_entry_size)
            if len(entry) != program_entry_size:
                raise PageSizeError(f"{path}: truncated program headers")
            kind, _, _, _, _, _, _, alignment = struct.unpack_from("<IIQQQQQQ", entry)
            if kind == 1:  # PT_LOAD
                alignments.append(alignment)
        if not alignments:
            raise PageSizeError(f"{path}: ELF has no PT_LOAD segments")
        return tuple(alignments)


def candidate_files(paths: list[Path]) -> list[Path]:
    candidates: set[Path] = set()
    for path in paths:
        if path.is_dir():
            candidates.update(item for item in path.rglob("*") if item.is_file())
        elif path.is_file():
            candidates.add(path)
        else:
            raise PageSizeError(f"input does not exist: {path}")
    return sorted(candidates)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("paths", nargs="+", type=Path)
    parser.add_argument("--page-size", type=int, default=DEFAULT_PAGE_SIZE)
    args = parser.parse_args()

    try:
        if args.page_size <= 0 or args.page_size & (args.page_size - 1):
            raise PageSizeError("--page-size must be a positive power of two")
        scanned = 0
        errors: list[str] = []
        for path in candidate_files(args.paths):
            alignments = load_alignments(path)
            if alignments is None:
                continue
            scanned += 1
            if any(alignment < args.page_size for alignment in alignments):
                rendered = ", ".join(f"0x{alignment:x}" for alignment in alignments)
                errors.append(
                    f"{path}: PT_LOAD alignment [{rendered}] is below 0x{args.page_size:x}"
                )
        if errors:
            raise PageSizeError("\n".join(errors))
        print(
            f"ELF page-size verification passed: scanned={scanned}, "
            f"pageSize={args.page_size}"
        )
        return 0
    except (OSError, struct.error, PageSizeError) as error:
        print(f"ELF page-size verification failed:\n{error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
