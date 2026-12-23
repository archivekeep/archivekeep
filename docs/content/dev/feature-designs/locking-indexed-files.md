---
title: 'Locking Indexed Files'
weight: 10
---

## Purpose & goals

Prevent accidental changes to files after they become part of a repository's index. An indexed file is expected to match the content whose checksum the repository records; making it read-only helps avoid unintentional edits that would break that expectation.

## Scope

- Apply to filesystem repositories, including plain, database-backed, and encrypted drivers.
- Lock a file after the repository saves it or adds an existing file to the index.
- Treat this as a safeguard against accidental modification, not as a security boundary or a replacement for integrity verification.

## Technical design

- Mark stored files read-only using filesystem permissions. For encrypted repositories, this applies to the stored encrypted file.
- Repository-managed operations that need to replace or remove a locked file may temporarily make it writable before proceeding.
- If the filesystem cannot apply or remove the read-only permission for a repository-managed operation, report the failure rather than silently treating the file as locked or unlocked.
- Users or other programs with permission to change filesystem permissions can still modify a file; repository integrity checks remain responsible for detecting content changes.

## Acceptance criteria

- Saving a file or adding an existing file to the index leaves the stored file read-only for plain, database-backed, and encrypted filesystem repositories.
- Repository-managed replacement and deletion continue to work for locked files.
- A file that is modified despite its read-only status can still be detected by the repository's normal integrity checks.