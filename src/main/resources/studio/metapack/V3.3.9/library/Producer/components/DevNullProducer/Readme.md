# Dev Null Producer

## Overview

Discards every payload without further processing.

## Configuration options

| Property | Meaning |
| --- | --- |
| `componentName` | The name of the component as displayed on diagrams. The name should be unique for the flow. The name will be used internally to reflect the bean created. |

## When to use

Use this terminal component to deliberately discard messages, for example while testing an upstream transformation. It does not verify delivery to an external system.
