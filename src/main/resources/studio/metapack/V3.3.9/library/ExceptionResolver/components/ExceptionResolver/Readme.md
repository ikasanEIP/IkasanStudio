# Exception Resolver

## Overview

Exception resolvers determine the action on a flow error, such as retrying, excluding the event and continuing, or stopping the flow.

## Testing

Exercise the configured failure policy deliberately and inspect the module-local Blue Console. Unexpected stopped/error states are not successful delivery. Distinguish expected business rejection from an unexpected runtime failure.
