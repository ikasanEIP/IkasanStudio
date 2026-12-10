# Logging Producer

## Overview

Logs the result of calling `toString()` on any Java object. It produces no downstream payload.

Use this producer to log at a step in the flow. Your own Consumers, Converters, Brokers and Producers can also log directly through SLF4J; new custom component stubs include a logger and commented examples. See the project Readme.txt for log levels and enabling debug output.

Ikasan 3.3.9 limitation: builder setters for regExpPattern/replacementText can leave the compiled replacement pattern uninitialised; LogProducer compiles it in setConfiguration(), whereas the regex builder setter mutates the existing configuration directly. Verify actual output before relying on custom labels. Prefer ordinary payload toString() logging, or SLF4J in a required user implementation for explicit labels. Do not edit generated factories as a workaround.

## Configuration options

| Property | Meaning |
| --- | --- |
| `logEveryNth` | Only display every 'nth' log message. |
| `regExpPattern` | Used in conjunction with replacementText, anything matching this regexp pattern will be replace by replacementText. |
| `replacementText` | Used in conjunction with regExpPattern, anything that matches regExpPattern will be replace with this replacementText. |

## Example flow

Scheduled Consumer → Converter → Logging Producer. Use the Converter to construct a meaningful payload from the timer signal. Logging Producer is terminal; use logging within a custom component when processing must continue. Avoid logging sensitive payload contents.
