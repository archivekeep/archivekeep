---
title: 'Sharing Device Information in Repositories'
weight: 10
---

## Purpose & goals

Share device information through repositories so other machines can identify which device performed shared activity, such as a verification check.

Goals:

- Let other machines resolve the source of shared activity using the current device’s information published through repositories.
- Keep one stable device identity and friendly name, stored separately from activity records.
- Timestamp information changes and use the newest known copy when a view combines information from multiple repositories, including repositories that have not yet received the latest update.

## Scope

- Manage information for the current app installation, represented by the `device` actor type.
- Keep device information separate from activity records; do not copy the device name into each file verification result.
- Do not rename other devices from this installation; their names are managed by the installations that own those identities.
- Do not manage information for other actor types, such as bots, or names of repository/storage connections.

## User experience

### App bar

- Add entry to dots menu in app bar to open settings.

### Settings

- Add a **Device name** setting on Android and desktop, allowing to edit the current friendly name.
- Explain that the name is stored on this machine and is shared with supported repositories when device history is published. Do not expose the stable ID in ordinary settings UI.

### Constraints and behavior

- Start with a platform-derived suggestion when the installation is first initialized; after initialization, treat the saved name as user-controlled rather than replacing it with a new hostname or model value.
- Allow Unicode names, trim leading and trailing whitespace, reject an empty result, and limit names to 64 characters. Do not require names to be unique.
- A rename changes only the display metadata. Existing references reference the same typed actor ID and are not rewritten.

## Technical design

### Device information and identity

- Store one `Device` entry per stable device ID, containing its friendly name and the timestamp of its latest information update.
- Keep the stable device ID unchanged when the friendly name or other device information changes.
- Use a typed `ActorReference` in activity records. Current records refer to their performer with type `device`; future types, such as `bot`, can be added without changing the record shape.
- Keep the current device profile in the installation's shared `configuration` DataStore, independent of any single repository. The store is intended for all installation-wide configuration, including user preferences and generated values such as the stable device ID, rather than a separate file for each feature. Its owner can update its information; repository entries are shared copies, not a way to edit the local profile.
- Let each installation publish or update only its own device information. A machine may display another device's published information but must not silently turn a local alias into that device's canonical information.

### Persistence and propagation

- Persist device information separately from activity records in the shared app-local `configuration.preferences_pb` DataStore and in each supported repository's known-device list. Filesystem repositories use a separate safe-updated file; SQLite and RocksDB repositories store known devices in the same database as the file index.
- Update the device information timestamp when its information changes or when the current device's profile must supersede a newer repository copy; when an unchanged copy is published without a conflict, preserve its original update timestamp.
- Make the timestamp strictly increase for successive updates to one device ID, using at least the previous timestamp plus one millisecond if the system clock has not advanced. For a local update, advance beyond the greatest timestamp observed for that ID in local storage and available repository known-device lists. If a repository later contains a newer copy, advance the locally managed profile timestamp beyond it without importing its metadata, persist the timestamp, and publish the local profile.
- Publish the current device information as soon as it changes to all opened, available supported repositories, and as soon as a supported repository becomes available. Do not wait for an activity-sharing operation.
- Expose a repository's known devices through the optional `Repo.repositoryKnownDevices: RepositoryKnownDevices` capability; repositories that do not support shared device information leave it unavailable.
- Update repository known-device lists atomically: filesystem repositories use the shared safe-file read/write utility, SQLite repositories use database transactions and a non-destructive migration from database version 1, and RocksDB repositories use a dedicated column family. Database-backed repositories share the existing database lifecycle between index and known-device access.
- Propagation is per repository and eventual: each repository can temporarily contain an older copy until it receives a newer update.
- Repositories that do not support shared device information do not receive it. The local device information remains available on this machine.

### Resolving different copies

- When a view combines device information from local storage and multiple repositories, choose the entry with the latest update timestamp for each stable device ID.
- Do not let an older copy replace a newer copy in a repository or combined view.
- If two different entries have the same timestamp, prefer the local profile for the current device; for other devices, use a deterministic tie-break so all views resolve the same entry.
- Resolving a newer shared copy for display does not silently overwrite the current device's locally managed profile.
- If no device information is available, show the stable ID as a fallback.

### Failure and edge cases

- If saving local device information fails, keep the existing information and show an error; do not report the update as successful.
- If publishing to a repository fails, keep the local update and report or log the publication failure without blocking the operation. Retry as soon as the repository becomes available again or another publication trigger occurs; do not defer retry until the next activity-sharing operation.
- A missing or unreadable repository entry must not prevent use of locally available device information; otherwise display the stable ID as a fallback until information is published again.
- Restoring the app's local identity data preserves the existing ID and name. Creating a genuinely separate installation creates a new ID rather than reusing another device's identity.

## Acceptance criteria

- A user can edit the current device name on Android and desktop, and the information survives app restart.
- Updating device information never changes the stable device ID or existing history references.
- Each update has a timestamp that is retained in repository copies and advances beyond the newest observed copy when needed, even if the local profile's previous timestamp is older.
- Combined views use the latest timestamped information available for each device, rather than whichever repository was read last.
- The updated information is published as soon as it changes to all opened, available supported repositories, and as soon as other supported repositories become available; unsupported repositories are not treated as having published it.
- Other devices resolve names from a repository's known-device list; activity records do not duplicate names.
- Empty names are rejected, duplicate names remain valid, and missing information falls back to a stable identifier.
