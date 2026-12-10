# JMS Map Message To Payload Converter

## Overview

Converts a JMS MapMessage into an FTP/SFTP Payload. This accepts a JMS message, not a plain Java Map. Content may be String (encoded with the runtime JVM default charset) or byte[] (preserved unchanged); missing or other content types fail conversion. By default content is read from content, and both payload ID and filename from fileName. Configure the ID field as id when using a sender that provides that key. Also reads referencePayload and relativePath; arbitrary message fields are not copied.

## Configuration options

| Property | Meaning |
| --- | --- |
| `contentAttributeName` | Name of the JMS map entry holding String or byte[] content. |
| `idAttributeName` | Name of the JMS map entry used as the payload ID. Use id to read an explicit ID field. |
| `fileNameAttributeName` | Name of the JMS map entry used as the output fileName attribute. |

## Example

Use contentAttributeName=content, idAttributeName=fileName and fileNameAttributeName=fileName for the default contract. When the sender uses the id key produced by Payload To Map Converter, set idAttributeName=id. The input must still be transported as a JMS MapMessage. Byte content is retained; missing or unsupported content fails conversion.

## Runtime API

This pack uses `jakarta.jms` for JMS.
