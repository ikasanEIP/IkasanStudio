# Exception Resolver

## Overview

Choose what the flow should do when a component throws an exception. A flow with its own
resolver uses these rules in place of module-wide exception settings.

Leave **Cause class** empty for an ordinary exception rule. To handle a particular cause,
enter its fully qualified Java name. For example, add a retry rule for an
`org.ikasan.spec.component.endpoint.EndpointException` caused by
`java.sql.SQLRecoverableException`. Add a second rule for the same outer exception with
the cause blank and choose `stop` for other endpoint failures.

By default Ikasan searches the cause chain. Select **Match only the immediate cause** to check
just the direct cause. Put specific cause rules first. Ikasan applies the first matching cause
rule before it considers a class-only rule. The application must have both classes on its classpath.

## Testing

Exercise an immediate match, a nested match and a different failure. Check the chosen action
in the module-local Blue Console. After a recoverable error, confirm the flow accepts later work.
Use `ignoreException` only for failures you intend to discard.
