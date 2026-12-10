# FTP Producer

## Overview

Delivers files to a remote FTP or SFTP server. A persistent store records metadata about delivered files.

## Configuration options

| Property | Meaning |
| --- | --- |
| `remoteHost` | Default('127.0.0.1') host name of the remote (S)FTP server where producer needs to deliver the file, matching the bundled test FTP server. |
| `remotePort` | Default(2121) port of the remote (S)FTP server where producer needs to deliver the file, matching the bundled test FTP server. A production (S)FTP server almost always uses 21 instead. |
| `outputDirectory` | Remote directory visible to the FTP login. Default / matches the bundled Studio test FTP server root, not the host filesystem root. Pair it with the consumer sourceDirectory. Use Show Test FTP Server Details / Show Test FTP Directory to confirm the directory exists and is writable. Provision a custom subdirectory before either flow starts; producer createParentDirectory does not ensure it exists before the consumer first polls. |
| `overwrite` | Default(false) Flag indicating whether the remote file can be overwritten on remote server. |
| `tempFileName` | Temporary filename to use for incomplete transfer. |

## Local testing

Use disposable files and the corresponding local harness. Select the individual component override, start the harness, then launch the module; overrides take effect on the next launch and do not change the saved endpoint. Verify actual file contents, first delivery and later delivery without restarting the flow. Retain normal connection settings for other endpoints.

The standard file-transfer input is a Payload. A generic Converter file recipe preserves an incoming filename, honours an explicit fallback or generates a fresh unique name on each call. Avoid filename collisions when overwrite is disabled.
