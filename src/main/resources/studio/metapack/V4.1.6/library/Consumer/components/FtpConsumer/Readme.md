# FTP Consumer

## Overview

This scheduled consumer uses an FTP message provider and supports absolute or relative schedules.

## Configuration options

| Property | Meaning |
| --- | --- |
| `remoteHost` | Default('127.0.0.1') host name of the remote (S)FTP server where consumer needs to connect. |
| `remotePort` | Default(2121) port of the remote (S)FTP server where consumer needs to connect, matching the bundled test FTP server. A production (S)FTP server almost always uses 21 instead. |
| `sourceDirectory` | Existing remote directory visible to the FTP login. Default / matches the bundled Studio test FTP server root; it is not the host operating-system root. Start the harness and use Show Test FTP Server Details / Show Test FTP Directory to confirm its files. For a paired local demo, use / on both producer and consumer unless a subdirectory has actually been created under the harness root. A missing or inaccessible directory can fail the scan with ClientCommandCdException. Verify directory listing and read/rename permissions before starting the consumer; do not depend on a scheduled producer creating the directory first. |
| `filenamePattern` | A full Java regular expression (not a shell glob) matched against candidate filenames on the remote server - e.g. '.*\.csv' matches any CSV file. A shell-style glob like '*.tmp' will fail at runtime with a PatternSyntaxException (a bare '*' has nothing to repeat) - use '.*\.tmp' instead. To match a literal filename, escape any regex-significant characters in it, particularly '.', e.g. 'invoice\.txt' (an unescaped 'invoice.txt' would also match 'invoiceXtxt', since '.' means "any character" in a regex). Defaults to '.*\.txt' (any .txt file), matching the bundled test FTP server's sample content. |
| `cronExpression` | Cron based expression dictating the invocation schedule for this component. Example, '*/5 * * * * ?' will fire every 5 seconds. |
| `destructive` | Deletes the file after successful consumption. Default is false. |
| `moveOnSuccess` | Default: false. Indicates indicating whether to move the processed file after successful consumption to different location defined by moveOnSuccessNewPath configuration. |
| `renameOnSuccess` | Default: false. Indicates indicating whether to rename the processed file after successful consumption. |
| `messageProvider` | Override the MessageProvider implementation only when needed; the provider determines the payload. See component documentation for supported providers and usage. |

## Detailed configuration

### messageProvider

Provide the classname that overrides and implements the default MessageProvider interface. The message provider is responsible for providing the message payload. Pre-built implementations you can wire in instead of writing your own: org.ikasan.component.endpoint.quartz.consumer.QuartzMessageProvider, org.ikasan.component.endpoint.quartz.consumer.CallBackMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.FileMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.CorrelatingFileMessageProvider, org.ikasan.component.endpoint.db.messageprovider.DbMessageProvider, org.ikasan.endpoint.sftp.consumer.SftpMessageProvider, org.ikasan.endpoint.ftp.consumer.FtpMessageProvider.

## Local testing

Use disposable files and the corresponding local harness. Select the individual component override, start the harness, then launch the module; overrides take effect on the next launch and do not change the saved endpoint. Verify actual file contents, first delivery and later delivery without restarting the flow. Retain normal connection settings for other endpoints.

Review source directory, file pattern and success handling; use disposable input because move/delete settings affect source files.
