# Email Producer

## Overview

Sends an email from an incoming EmailPayload. Place an **Email Converter** upstream to build that EmailPayload from the preceding payload.

## Configuration options

| Property | Meaning |
| --- | --- |
| `toRecipient` | A single To recipient. At least one recipient must be provided across To, CC or BCC. |
| `mailSubject` | Email subject line. |
| `hasAttachment` | Default: false. Set to true if the email includes attachments. This only opens the gate to send them - the attachment bytes themselves must be added to the EmailPayload by the upstream **Email Converter** (via addAttachment), this flag does not attach anything by itself. |
| `mailSmtpHost` | The host name of the mail server for the SMTP protocol. Overrides mailhost. |
| `mailSmtpPort` | Default(25). The port number of the mail server for the SMTP protocol. If not specified the protocol's default port number is used. |

## Local testing

Use the local mail harness with a disposable test project. Select the per-component Harness override, start the harness, and launch the module. Verify the inbox; the override applies on the next launch and does not rewrite the configured endpoint.

For an attachment recipe, both the producer hasAttachment flag and the converter attachment call must be enabled. Otherwise the attachment may be ignored.
