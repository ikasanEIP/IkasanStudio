# Translator

## Overview

Implement the required in-place transformation in the generated translator class. The payload type must be mutable.

## Configuration options

| Property | Meaning |
| --- | --- |
| `userImplementedClassName` | The name of the class that contain the custom translation, the IDE will create a template for this class, the user  must provide the implementation. |
| `configuration` | Provide the bean type that contains bespoke configurations for this component. |

## Runtime behaviour

The translator changes the existing mutable payload rather than replacing it. For transformations that create a new type, use Converter. Test both the changed fields and the resulting payload contract.
