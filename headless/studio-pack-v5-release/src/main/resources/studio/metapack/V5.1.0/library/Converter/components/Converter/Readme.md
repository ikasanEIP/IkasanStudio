# Converter

## Overview

Implement the required transformation in the generated converter class. Configure its source and target Java types through the component properties.

## Configuration options

| Property | Meaning |
| --- | --- |
| `conversionRecipeId` | Select a recipe to set its source and target types. Leave empty for a custom converter. Recipe and configuration changes require approval before replacing existing implementation code. |
| `fromType` | The type of data we expect to come into the converter, e.g. java.lang.Object or java.lang.String - enter just the plain class name. If the upstream component's own Output: text ends with an annotation like '(auto-converted)', that's an explanatory note, not part of the type - do not paste it in here. |
| `toType` | The type of data we expect to be the output of the converter. This can be any Java class. |
| `recipeCharset` | Charset for text encoding and decoding. Used by recipes only; default UTF-8. Invalid text is rejected. |
| `recipeFilename` | Filename to use when the incoming payload has no fileName attribute. Leave blank for automatic naming: FTP/SFTP output gets a unique name (flow, converter, timestamp and a UUID) so repeat deliveries never collide with a file already on the server; email attachments use message.dat. Set a value here to use a fixed name instead. If this component already has a value here from before automatic naming existed, it is kept as-is (including message.dat) and used as a fixed name - clear it to switch to automatic naming. |
| `recipeMediaType` | MIME media type for an email attachment. Default application/octet-stream. |
| `recipeEmailBody` | Email body accompanying an attachment; the actual filename is appended automatically when left unset (deliberately no static default here - affectsUserImplementedClass properties are auto-filled with their default the moment a component is first configured, and a literal default couldn't contain the real, only-known-at-runtime filename anyway). Not used by the email-body recipe. Deliberately doesn't claim a file is attached - by default the generated attachment code is commented out (see the Email Producer's **hasAttachment** property), so a body implying one always exists would send developers chasing a bug that isn't there. |

## Conversion recipes

Select a suggested recipe using the declared upstream output and downstream input, then check the proposed Java types and settings. Apply with **Update Code**. A recipe creates one visible component and one user implementation, not a runtime recipe engine. Clear the selection for custom mapping. Type labels alone never transform a payload.

Recipes cover file-transfer payloads, JMS text/bytes/maps, email bodies and attachments. Local-file extraction rejects empty or multi-file batches: split or supply custom batch handling. Text defaults to UTF-8; null/unsupported content and malformed text fail rather than silently changing data. Small JMS/local-file recipes enforce a 16 MiB limit; use custom streaming for larger content.

For FTP/SFTP, an incoming filename is preserved; otherwise an explicit fallback is honoured or a fresh unique filename is generated per call. For email attachments the fallback is message.dat. To send attachments, enable the Email Producer hasAttachment property and uncomment the generated attachment call together. Existing developer implementations require normal regeneration confirmation.

## Input and output types

Studio compares declared types conservatively, not arbitrary Java execution or inheritance. Inspect and test real payloads; no warning does not prove compatibility.

## Custom Java example

For a custom converter with source and target type java.lang.String, complete the generated method. This example uppercases a non-null text payload without changing the generated factory:

```java
public String convert(String payload) {
    return payload.toUpperCase(java.util.Locale.ROOT);
}
```

Define and test your actual null-handling and business conversion requirements. A configured recipe instead supplies its own generated implementation.
