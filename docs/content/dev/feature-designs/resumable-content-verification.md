---
title: 'Resumable Content Verification'
weight: 10
---

## User perspective

### Purpose

Verification can be a long process, especially for large repositories.

Resumable content verification allows for faster repeat checks by avoiding reverification of files that have already been verified recently.

### Behavior design

Preconditions:

- The repository index defines the expected file paths and SHA-256 checksums. A file's indexed size may be unknown.

Verification modes:

- Continue verification may reuse a recent successful local checksum verification, but still checks that the file exists and, when its indexed size is known, that its current size matches. The option is available only when local verification history exists for this repository registration; shared history, including records from this machine, does not make it available or authorize a quick check.
- Full verification attempts a fresh content checksum for every available indexed file. It does not reuse cached successful checksum results.
- The preparation dialog lets the user choose between the available modes and shows the estimated number of checksum reads for each available mode. When local verification history is absent, Continue is disabled, its explanatory information is hidden, and Full is selected. History may exist without any individual record being eligible for a quick check; estimates remain preparation-time estimates, not counts of files that will succeed, and file availability and cache revalidation during execution can change the actual work.

Results and storage:

- The verification dialog classifies each successful file by the work done in this run: `deeply verified` means its content was read and its checksum matched the index; `quick checked` means a recent successful local checksum result was reused after the file's existence and known indexed size were checked. Continue verification can produce both categories in one run. These are display categories, not new `FileVerificationRecord` outcomes; a quick check does not create or refresh a checksum-verification record.
- Missing files, checksum or size mismatches, and files that could not be verified are reported separately and never counted as deeply verified or quick checked. Show only completed outcomes in these success counts; keep files not yet checked separate, especially when the operation is cancelled. Do not describe a repository as completely verified unless a full verification completes and every indexed file is successfully deeply verified.
- Local verification records are stored in an application-wide local SQLite database, scoped by the repository registration key (`RepositoryURI`). This key resolves the repository's local history and prevents one registered repository from authorizing skips in another. A location change that changes the registration key starts a separate history namespace.
- Repository-side records are stored in the repository to share history between devices and prioritize work. They are not local skip authority, including records written by this device and later read back from the repository.
- A result is persisted as soon as the individual file's verification finishes. Local and repository writes are independent; failure of either write is logged to the error log and does not fail that file's verification or stop the run. The dialog warns if any result was not successfully preserved in one or both stores.
- The verification dialog offers a `Delete verification cache for this machine` action with a confirmation before deletion. It deletes local records only for the open repository's registration key and repository-side records only for the current device actor in that repository. It does not delete files, index data, local records for other repositories, or records belonging to other devices.
- Deletion attempts the local and repository-side stores independently. Report whether both stores were cleared, only one was cleared, or neither was cleared; log each store failure, and do not claim the cache was fully deleted after a partial failure. If repository-side records are unsupported or unavailable, still attempt local deletion and explain that shared history could not be cleared.
- The action is unavailable while verification is running. If invoked while a prepared verification is awaiting execution, discard that preparation and prepare again after the deletion attempt so mode availability, Continue information, and checksum-read estimates reflect the resulting stores. If local history was deleted, disable Continue, hide its information, and select Full even if shared history remains; after a partial or failed deletion, use whatever local history remains. Shared history can affect ordering but never authorize a quick check.
- If a registered repository is forgotten, offer to keep or delete its local history. Keeping it allows the same registration key to reuse the records if registered again. One-month garbage collection for retained orphaned records is a possible follow-up, not part of this design.

Process behaviour:

- In continue mode, skip the checksum only when a successful local checksum verification exists for the same registration key, path, indexed checksum, and known indexed size, and is no more than 24 hours old. A size-only check does not refresh this checksum-verification timestamp. If a cached candidate fails the final existence or size check, invalidate the quick-check candidate and perform checksum verification when the file is available; report missing or unreadable files as failures instead.
- Missing files are never considered verified and are checked every run; record them as missing rather than attempting a checksum. A changed indexed checksum or known size, a stale result, a prior unsuccessful result, or no local result requires checksum verification. For a file whose checksum must be read, determine its outcome in this order: checksum mismatch, size mismatch, then verified; size comparison is last, so a file that differs in both checksum and size is reported as a checksum mismatch.
- During execution and at completion, the dialog shows actual completed counts for deeply verified and quick checked files, separately from failures and files not yet checked. The preparation-time checksum-read estimates are not reused as progress or success counts. Full verification seeks to deeply verify every indexed file, but missing, unreadable, mismatching, or unattempted files prevent a claim that the repository was completely verified.
- Before using a cached result, preparation compares it with the current index. The resulting plan uses that preparation-time snapshot; index changes after preparation do not retroactively alter skip decisions in the running operation.
- A cached checksum result cannot detect content damage or deletion that occurs after its verification, and the final existence/size check cannot detect same-size corruption. Users should choose full verification after replacing or suspecting a repository copy. Re-registering a location with the same registration key does not identify a replacement at that same location.
- Shared history and results from other machines never authorize skipping. For each file with history, calculate its prioritization timestamp as the average of this machine's local verification timestamp and the newest verification timestamp reported by any other machine. If one side is missing, use the timestamp that exists; files without any history are checked first. Order the remaining pending files from oldest calculated timestamp to newest.
- A file that cannot be read is recorded as `UNABLE_TO_VERIFY`, the run logs the error and continues with later files. Cancellation stops the run and does not turn unattempted files into failures.
- A size-only pass over a cached checksum result does not write a new successful checksum record or refresh its verification timestamp. A result-store write failure does not alter the verification outcome. The run continues, records/logs the preservation failure, and displays a warning in the dialog when the operation completes.

### Scope

- Supported scope: locally verifiable repositories on Android and desktop.
- Out of scope: verification of remote S3, Google Drive, and gRPC repositories.

### Acceptance criteria

Acceptance criteria aren't strictly defined. Follow purpose, design and scope.

## Technical design

### Verification records

Verification of each file stores a `FileVerificationRecord`, which contains:

- performer of the verification through a typed `ActorReference` containing actor type and ID,
- path of the verified file within the repository,
- outcome (`VERIFIED`, `MISSING`, `CHECKSUM_MISMATCH`, `SIZE_MISMATCH`, or `UNABLE_TO_VERIFY`),
- expected indexed SHA-256 checksum,
- actual SHA-256 checksum when a checksum was computed,
- expected indexed file size when known,
- actual file size when it could be read,
- timestamp of the verification (start time),
- duration of the verification (end time - start time),

Only retain the latest result per actor type, actor ID, and path within the corresponding repository namespace.

### Local verification records

Local `FileVerificationRecord` entries are associated with the repository registration key and stored in a SQLite database in the application data directory.

### Verification records shared in repository

Repository-side records are supported only by database-based repository drivers and are stored in their databases.

### Data-at-rest

#### Local application history

- Store local history in `verification-history.db` in the platform-provided application data directory. On desktop, use `$XDG_DATA_HOME/archivekeep/verification-history.db`, or `$HOME/.local/share/archivekeep/verification-history.db` when `XDG_DATA_HOME` is unset. On Android, use the application data directory.
- Store `FileVerificationRecordEntity` in a table with this schema; retain the table name, column names, types, nullability, and primary key:

```sql
CREATE TABLE IF NOT EXISTS `FileVerificationRecordEntity` (
    `namespace` TEXT NOT NULL,
    `actorType` TEXT NOT NULL,
    `actorId` TEXT NOT NULL,
    `path` TEXT NOT NULL,
    `outcome` TEXT NOT NULL,
    `expectedChecksumSha256` TEXT NOT NULL,
    `actualChecksumSha256` TEXT,
    `expectedSize` INTEGER,
    `actualSize` INTEGER,
    `startedAtMillis` INTEGER NOT NULL,
    `durationMillis` INTEGER NOT NULL,
    PRIMARY KEY(`namespace`, `actorType`, `actorId`, `path`)
);
```

- Set the local `namespace` to exactly `RepositoryURI.toString()`, formatted as `<driver>:<data>` without the `archivekeep:repo:` prefix. Read registered repositories from `registry.preferences_pb` in the application data directory (desktop: `$XDG_DATA_HOME/archivekeep/registry.preferences_pb`, falling back to `$HOME/.local/share/archivekeep/registry.preferences_pb`; Android: application data directory). Read the `registered_repositories` string-set preference; each item JSON-encodes a `RegisteredRepository` whose `uri` uses the `archivekeep:repo:<driver>:<data>` serializer form. Decode the URI and use its `toString()` value as the local-history namespace. Do not normalize the URI, driver, data, or file path when matching existing rows.
- Set the current device actor to `actorType = "device"` and use the installation UUID stored as `device_id` in `configuration.preferences_pb` for `actorId`. Preserve this ID across upgrades. Keep `configuration.preferences_pb` in the application data directory on both platforms; it also contains `device_name` and `device_updated_at_millis`.

#### Repository-shared history

- In SQLite repositories, store shared records in the existing `.archive/archivekeep.db` Room `ArchiveDatabase` at schema version `3`, using the same table schema above. Set `namespace` to the literal string `repository`; use actor and path columns to distinguish records. Keep this separate from the registration-key namespace in the local application database.
- In RocksDB repositories, store records in `.archive/rocksdb` in the `fileVerificationRecords` column family. Use the per-repository database directory as the namespace; do not add a namespace field to the RocksDB key or value. Encode keys and values as the following proto3 messages in package `archivekeep.rocksdb`:

```proto
message FileVerificationRecordKeyModel {
  string actorType = 1;
  string actorId = 2;
  string path = 3;
}

message FileVerificationRecordModel {
  string actorType = 1;
  string actorId = 2;
  string path = 3;
  string outcome = 4;
  string expectedChecksumSha256 = 5;
  optional string actualChecksumSha256 = 6;
  optional int64 expectedSize = 7;
  optional int64 actualSize = 8;
  int64 startedAtMillis = 9;
  int64 durationMillis = 10;
}
```

#### Record encoding and replacement

- Store actor type, actor ID, repository-relative path, outcome name, and checksum values as strings without case or path normalization. Use exactly these outcome strings: `VERIFIED`, `MISSING`, `CHECKSUM_MISMATCH`, `SIZE_MISMATCH`, and `UNABLE_TO_VERIFY`.
- Always store the expected checksum. Store actual checksum and sizes as nullable SQLite columns and preserve their presence in RocksDB using proto3 `optional` fields.
- Store sizes as signed 64-bit byte counts (`INTEGER` in SQLite and `int64` in protobuf). Store `startedAtMillis` as the verification start time in Unix epoch milliseconds and `durationMillis` as elapsed milliseconds. Do not convert either value to seconds or a formatted date.
- In SQLite, perform the upsert read, comparison, and write inside an immediate transaction. In RocksDB, serialize the key message as the key and duplicate actor and path in the value; compare the stored value's timestamp before replacing it, and request a flush after writes. Use the existing repository store and column family.

Keep demo history in memory. For repository drivers without the optional repository verification-record capability, do not create or expect repository-shared records.
