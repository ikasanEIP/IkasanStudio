# Email Converter

## Overview

Builds the `org.ikasan.component.endpoint.email.producer.EmailPayload` required by an **Email Producer**, including the email body and any attachments. Place an Email Producer immediately downstream.

## Configuration options

| Property | Meaning |
| --- | --- |
| `fromType` | The type of data coming into this converter from the previous component in the flow, e.g. java.lang.Object or java.lang.String - enter just the plain class name. If the upstream component's own Output: text ends with an annotation like '(auto-converted)', that's an explanatory note, not part of the type - do not paste it in here. |
| `userImplementedClassName` | The name of the class that will build the EmailPayload, the IDE will create a template for this class, the user must fill in the email body/attachment logic. |

## Example

Place before Email Producer to build an EmailPayload. If using a generic Converter attachment recipe instead, enable hasAttachment on the Email Producer and uncomment the generated attachment call together. Verify the resulting email and attachments in a test inbox.
