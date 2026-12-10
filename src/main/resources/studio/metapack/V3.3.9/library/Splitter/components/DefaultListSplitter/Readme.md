# Default List Splitter

## Overview

A ready-made, no-code splitter for the common case where the incoming payload is already a `java.util.List`. It performs no transformation; it unwraps the list into one message per item.

- **Input:** A single payload that is itself a list of 1 to n objects

- **Output:** 1 to n separate messages, each message containing one of the objects from that list, in the same order

If you need to derive the split items rather than just unwrap an existing list (for example, splitting a String on a delimiter, or splitting one object into several different objects), use the Splitter component instead; it lets you write that logic yourself.

## Configuration options

| Property | Meaning |
| --- | --- |
| `componentName` | The name of the component as displayed on diagrams. The name should be unique for the flow. The name will be used internally to reflect the bean created. |

## Example

| Incoming message | Outgoing message | Payload |
| --- | --- | --- |
| List containing AA, BB, CC | 1 | AA |
| Same list | 2 | BB |
| Same list | 3 | CC |

Each downstream component must accept an individual list item, not the original list.
