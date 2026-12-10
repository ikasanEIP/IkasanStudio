# Local File Consumer

## Overview

Looks for files on this host in the configured directory. The cron expression controls how often it checks.

Set the optional `logMatchedFilenames` property to log the full path of each matched file. Move or remove processed files; otherwise, the same files will be processed repeatedly.

## Configuration options

| Property | Meaning |
| --- | --- |
| `filenames` | A comma-separated list where each entry is compiled as a full Java regular expression (not a literal filename or a shell glob) and matched against candidate filenames - e.g. '.*\.csv' matches any CSV file. To match a literal filename, escape any regex-significant characters in it, particularly '.', e.g. 'invoice\.txt' (an unescaped 'invoice.txt' would also match 'invoiceXtxt', since '.' means "any character" in a regex). Files are assumed to be in the same directory as the running ikasan application, or one of its subdirectories (see directoryDepth), unless overridden via configuration. |
| `cronExpression` | Cron based expression dictating the invocation schedule for this component. Example, '*/5 * * * * ?' will fire every 5 seconds. |
| `logMatchedFilenames` | Default: false. Write any matching filenames found to the log files as additional information. |
| `messageProvider` | Override the MessageProvider implementation only when needed; the provider determines the payload. See component documentation for supported providers and usage. |

## Detailed configuration

### messageProvider

Provide the classname that overrides and implements the default MessageProvider interface. The message provider is responsible for providing the message payload. Pre-built implementations you can wire in instead of writing your own: org.ikasan.component.endpoint.quartz.consumer.QuartzMessageProvider, org.ikasan.component.endpoint.quartz.consumer.CallBackMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.FileMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.CorrelatingFileMessageProvider, org.ikasan.component.endpoint.db.messageprovider.DbMessageProvider, org.ikasan.endpoint.sftp.consumer.SftpMessageProvider, org.ikasan.endpoint.ftp.consumer.FtpMessageProvider.

## Local testing

Use a disposable input directory and test the filename pattern. Verify first delivery, idle readiness and a later file without restarting the flow. A batch may contain multiple files: split before a single-file recipe or supply explicit batch handling.
