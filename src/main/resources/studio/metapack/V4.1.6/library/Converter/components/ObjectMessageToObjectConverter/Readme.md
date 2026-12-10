# JMS Object Message To Object Converter

## Overview

Unwraps a JMS ObjectMessage into the plain Java object serialised inside it by calling ObjectMessage.getObject() and passing that object on to the rest of the flow. Use this directly after a JMS consumer when the upstream sender put a serialized Java object on the queue (via ObjectMessage) rather than text/XML/JSON, so the flow works with the real object instead of the JMS message wrapper.

## Configuration options

| Property | Meaning |
| --- | --- |
| `componentName` | The name of the component as displayed on diagrams. The name should be unique for the flow. The name will be used internally to reflect the bean created. |

## Example

Spring JMS Consumer (autoContentConversion=false) → JMS Object Message To Object Converter → a component accepting the actual object type. Both applications need compatible serialized class definitions. For ordinary text or JSON use an appropriate text conversion instead.

## Runtime API

This pack uses `jakarta.jms` for JMS.
