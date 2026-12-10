# Object To XML String Converter

## Overview

**Ikasan class:** ObjectToXMLStringConverter

Marshals a plain Java object into an XML string using JAXB. The object's class must be JAXB-annotated (or otherwise buildable into a JAXBContext) - any nested/referenced types it needs must be reachable from its own annotations, since only one root class is supplied here.

**Note:** this expects the payload to already be the plain object, not a raw JMS message - if the upstream component is a JMS consumer, place a JMS Object Message To Object Converter directly before this one to unwrap the ObjectMessage first.

## Configuration options

| Property | Meaning |
| --- | --- |
| `objectClass` | The fully qualified, JAXB-annotated class to marshal. JAXBContext is built from this one class, so any other types it references must be reachable from its own JAXB annotations. |

## Example

Spring JMS Consumer → JMS Object Message To Object Converter → Object To XML String Converter → Logging Producer. Set objectClass to the full Java class name and use the JAXB namespace for this runtime. Verify actual XML with representative objects.

## Runtime API

This pack uses `jakarta.jms` for JMS. Use `jakarta.xml.bind` JAXB annotations.
