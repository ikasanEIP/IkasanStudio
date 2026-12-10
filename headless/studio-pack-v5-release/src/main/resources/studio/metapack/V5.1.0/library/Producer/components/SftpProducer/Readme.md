# SFTP Producer

## Overview

Delivers files to a remote FTP or SFTP server. A persistent store records metadata about delivered files.

## Configuration options

| Property | Meaning |
| --- | --- |
| `remoteHost` | Default('127.0.0.1') host name of the remote (S)FTP server where producer needs to deliver the file. |
| `remotePort` | Default(22) port of the remote (S)FTP server where consumer needs to connect. |
| `outputDirectory` | Remote directory where to deliver the file. |
| `knownHostsFilename` | Known-hosts file used for SFTP server identity verification with key-based authentication. A common location is ~/.ssh/known_hosts; select an existing readable file and use its resolved absolute path rather than assuming Java expands ~. Verify the host and port entry and fingerprint through a trusted source. ssh-keyscan can collect a key but does not authenticate it. Do not blindly trust a scanned key or disable verification to make a demonstration work. Password-based connections do not read this field in this connector. |
| `overwrite` | Default: false. When enabled, an existing remote file with the same name may be replaced. The remote SFTP server must permit deletion or replacement of the destination. |
| `tempFileName` | Temporary filename to use for incomplete transfer. |

## Local testing

Use disposable files and the corresponding local harness. Select the individual component override, start the harness, then launch the module; overrides take effect on the next launch and do not change the saved endpoint. Verify actual file contents, first delivery and later delivery without restarting the flow. Retain normal connection settings for other endpoints.

The standard file-transfer input is a Payload. A generic Converter file recipe preserves an incoming filename, honours an explicit fallback or generates a fresh unique name on each call. Avoid filename collisions when overwrite is disabled.
