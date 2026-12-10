# Splitter

## Overview

Implement the split operation from `fromType` to multiple `toType` payloads.

The splitter must return at least one payload. A null or empty list causes the flow to fail at runtime.

## Configuration options

| Property | Meaning |
| --- | --- |
| `fromType` | The input parameter type of split(fromType payload). This can be a single value or a collection, such as java.lang.String or `java.util.List<java.lang.String>`. The method returns `java.util.List<toType>`. |
| `toType` | The type of each element in the list returned by split(). For string outputs, use java.lang.String; Studio generates a `java.util.List<java.lang.String>` return type. By default, each element is sent separately to the next component. |
| `userImplementedClassName` | The name of the class that contain the custom conversion, the IDE will create a template for this class, the user  must provide the implementation. |

## Example

Use a custom Splitter to derive multiple items from a single payload. Test the resulting count, order and expected values. Use Default List Splitter when the input is already a list.

## Custom Java example

For source and target type java.lang.String, the generated split method can derive one item per comma-separated field:

```java
public java.util.List<String> split(String payload) {
    return java.util.Arrays.asList(payload.split(",", -1));
}
```

This is a simple delimiter example, not a CSV parser. Choose and test the error policy for null or malformed inputs.
