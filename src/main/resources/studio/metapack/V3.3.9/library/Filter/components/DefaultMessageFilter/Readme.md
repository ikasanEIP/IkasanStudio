# Default Message Filter

## Overview

Implement a small **FilterRule** (`accept(message): boolean`), which Ikasan's **DefaultMessageFilter** wraps for you.

Prefer this over plain **Message Filter** if you already have a reusable FilterRule to plug in, or you'd rather return a boolean than remember whether to hand back the message or null yourself.

## Configuration options

| Property | Meaning |
| --- | --- |
| `userImplementedClassName` | The name of the class that will contain the custom filter rule (implementing org.ikasan.spec.component.filter.FilterRule), the IDE will create a template for this class, the user must provide the implementation. |
| `fromType` | The type of data we expect to come into the filter. This can be any Java class. |

## Testing

Implement the rule in the user class and test true and false outcomes. Use the Message Filter for a custom implementation of the full Filter interface.

## Custom rule example

With fromType set to java.lang.String, the generated FilterRule can accept only nonblank text:

```java
public boolean accept(String payload) {
    return payload != null && !payload.isBlank();
}
```

This is an example method for the generated user class, not a complete standalone class.
