# Single Recipient Router

## Overview

Use this router to select at most one route, such as routeA or routeB, but not both.

Configure at least two route names; with only one, there is no choice to make.

## Configuration options

| Property | Meaning |
| --- | --- |
| `routeNames` | A comma-separated list of route names your router logic (see the generated class) picks exactly one from per message. At least two are required - with only one, there would be nothing to actually route between. |
| `fromType` | The type of data we expect to come into the router. This can be any Java class. |

## Example

Configure routeA and routeB and implement the choice in the generated user class. Test each route using representative input. Use Multi Recipient Router for delivery down multiple routes.
