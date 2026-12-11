# Debug Flow Event

## Overview

Insert this probe before or after the component you are investigating. Regenerate and start the module in Debug mode. Set a breakpoint in the generated `debug(EventSnapshot snapshot)` method opened by **Jump to Code**.

The snapshot shows the identifier, related identifier, timestamp and payload type. It retains immutable scalar values and copies bounded primitive arrays into immutable lists. Other values are described by type with a reason their contents are unavailable. Inspect the snapshot in the breakpoint frame.

Studio infers the payload type from the preceding component when available. Ikasan forwards the original event and payload. The probe does not send snapshot contents to the application log.
