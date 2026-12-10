# Multi Recipient Router

## Overview

Use this router to send a payload to one or more routes, such as both routeA and routeB.

Unlike the Single Recipient Router there is no "default" fallback - the router must always return at least one route name, it can never return zero.

Each matched route runs to completion, in order, before the next one starts. By default, the payload is cloned before being sent down each route (except the last) so routes cannot affect each other by mutating a shared payload.

## Configuration options

| Property | Meaning |
| --- | --- |
| `routeNames` | A comma-separated list of route names your router logic (see the generated class) selects from per message - it must choose at least one, but may choose several (e.g. return two of them together to fan the payload out to both). |
| `fromType` | The type of data we expect to come into the converter. This can be any Java class. |

## Example

Configure routeA and routeB, then implement the router to return the selected route names. Verify both selected routes and their ordering with representative input; do not assume route payload mutation is shared.
