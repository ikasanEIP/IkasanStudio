# Scheduled Consumer

## Overview

This time-based consumer supports absolute or relative schedules.

By default, `messageProvider` uses QuartzMessageProvider and sends the raw Quartz JobExecutionContext downstream: a timer signal rather than business data. Local File, FTP and SFTP Consumers configure more specialised providers. Override `messageProvider` when those components do not fit; the selected provider determines the downstream payload type.

## Configuration options

| Property | Meaning |
| --- | --- |
| `cronExpression` | Cron based expression dictating the invocation schedule for this component. Example, '*/5 * * * * ?' will fire every 5 seconds. |
| `timezone` | Optional. The timezone the cronExpression schedule is evaluated in, e.g. 'America/New_York' or 'Europe/London'. If left unset, the JVM's own default timezone is used — only set this if the schedule needs to run consistently in a specific timezone regardless of where the module is deployed. |
| `eager` | Default: false. When true, immediately re-invoke this consumer after a successful run instead of waiting for the next cron fire, capped by maxEagerCallbacks. Only useful once messageProvider is overridden with a custom implementation that signals 'no more work' by returning null from invoke() - as the file-based consumers' providers do (e.g. FileMessageProvider, FtpMessageProvider). The default QuartzMessageProvider never returns null, so leaving eager enabled without also overriding messageProvider will make the consumer re-fire continuously instead of following the cron schedule. |
| `messageProvider` | Default QuartzMessageProvider emits a timer signal. Override for a custom payload; complete the generated invoke(JobExecutionContext) implementation. See full documentation. |

## Detailed configuration

### messageProvider

Provide the classname that overrides and implements the default MessageProvider interface. The message provider is responsible for providing the message payload. Studio creates a protected implementation in user/ with invoke(JobExecutionContext); complete that method to return your payload. For simple periodic samples, leave messageProvider unset and use a Converter after the default timer signal. Pre-built implementations you can wire in instead of writing your own: org.ikasan.component.endpoint.quartz.consumer.QuartzMessageProvider, org.ikasan.component.endpoint.quartz.consumer.CallBackMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.FileMessageProvider, org.ikasan.component.endpoint.filesystem.messageprovider.CorrelatingFileMessageProvider, org.ikasan.component.endpoint.db.messageprovider.DbMessageProvider, org.ikasan.endpoint.sftp.consumer.SftpMessageProvider, org.ikasan.endpoint.ftp.consumer.FtpMessageProvider.

## Example

For a five-second timer, configure:

```properties
cronExpression=*/5 * * * * ?
```

This is the component setting, not the generated fully qualified property key. Leave messageProvider unset and eager false for a simple periodic timer. To create business data, add a Converter after the timer. Confirm initial and subsequent delivery in the same running application.
