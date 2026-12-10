# Message Filter

## Overview

Implement Ikasan's **Filter** interface directly and decide whether to pass or discard each payload.

Prefer this over **Default Message Filter** unless you specifically want a small, reusable **FilterRule** instead (see that component) - the two behave almost identically once generated, so pick whichever building block you'd rather write to.

## Configuration options

| Property | Meaning |
| --- | --- |
| `userImplementedClassName` | The name of the class that contain the custom filter, the IDE will create a template for this class, the user  must provide the implementation. |
| `fromType` | The type of data we expect to come into the filter. This can be any Java class. |

## Testing

Exercise both accepted and rejected payloads and evaluation failure. Rejection is normal filtering, not an evaluation exception.
