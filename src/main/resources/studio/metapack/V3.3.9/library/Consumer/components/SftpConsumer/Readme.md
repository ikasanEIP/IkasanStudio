# SFTP Consumer

## Overview

This is a variation of the Scheduled Consumer, backed by an SFTP message provider and configured with either an absolute or relative schedule.

## Configuration options

| Property | Meaning |
| --- | --- |
| `remoteHost` | Default('127.0.0.1') host name of the remote (S)FTP server where consumer needs to connect. |
| `remotePort` | Default(22) port of the remote (S)FTP server where consumer needs to connect. |
| `sourceDirectory` | Remote directory from which to discover files, e.g. /home/myuser/inbound. Unless the SFTP server is explicitly configured to chroot the session to the account's home directory, this path resolves against the server's real filesystem root, NOT the home directory - a value like '/inbound' will not automatically mean '/inbound'. If in doubt, use the full absolute path on the server rather than assuming home-relative resolution: a wrong path here causes the consumer to silently find zero files, with no error logged. |
| `filenamePattern` | A full Java regular expression (not a shell glob) matched against candidate filenames on the remote server - e.g. '.*\.csv' matches any CSV file. A shell-style glob like '*.tmp' will fail at runtime with a PatternSyntaxException (a bare '*' has nothing to repeat) - use '.*\.tmp' instead. To match a literal filename, escape any regex-significant characters in it, particularly '.', e.g. 'invoice\.txt' (an unescaped 'invoice.txt' would also match 'invoiceXtxt', since '.' means "any character" in a regex). Defaults to '.*\.txt' (any .txt file). |
| `cronExpression` | Cron based expression dictating the invocation schedule for this component. Example, '*/5 * * * * ?' will fire every 5 seconds. |
| `knownHostsFilename` | Known-hosts file used for SFTP server identity verification with key-based authentication. A common location is ~/.ssh/known_hosts; select an existing readable file and use its resolved absolute path rather than assuming Java expands ~. Verify the host and port entry and fingerprint through a trusted source. ssh-keyscan can collect a key but does not authenticate it. Do not blindly trust a scanned key or disable verification to make a demonstration work. Password-based connections do not read this field in this connector. |
| `destructive` | Default: false. Deletes the file after successful consumption. |
| `moveOnSuccess` | When true, move files to moveOnSuccessNewPath after successful consumption. Cannot be combined with destructive or renameOnSuccess. Leave unset to use the runtime default, false. |
| `messageProvider` | Override the MessageProvider implementation only when needed; the provider determines the payload. See component documentation for supported providers and usage. |

## Detailed configuration

### messageProvider

Provide the classname that overrides and implements the default MessageProvider interface. The message provider is responsible for providing the message payload. Pre-built implementations you can wire in instead of writing your own: org.ikasan.component.endpoint.quartz.consumer.QuartzMessageProvider, org.ikasan.component.endpoint.quartz.consumer.CallBackMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.FileMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.CorrelatingFileMessageProvider, org.ikasan.component.endpoint.db.messageprovider.DbMessageProvider, org.ikasan.endpoint.sftp.consumer.SftpMessageProvider, org.ikasan.endpoint.ftp.consumer.FtpMessageProvider.

## Local testing

Use disposable files and the corresponding local harness. Select the individual component override, start the harness, then launch the module; overrides take effect on the next launch and do not change the saved endpoint. Verify actual file contents, first delivery and later delivery without restarting the flow. Retain normal connection settings for other endpoints.

Review source directory, file pattern and success handling; use disposable input because move/delete settings affect source files.
