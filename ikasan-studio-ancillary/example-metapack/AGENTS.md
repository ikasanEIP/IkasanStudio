# External Ikasan 4 pack authoring

## Authoring rules

Use Java for generated applications, runtime adapters, authoring helpers and tests. Use a small
Kotlin adapter only for a specific IntelliJ API and document that dependency.

Use the published library API for component construction. Make Spring registration, bean names and
types, the factory call and the origin and order of its arguments visible in generated Java. Preserve
configuration placeholders and give distinct instances distinct identities. Flag missing information
from runtime exports for review. Verify generated wiring with the published binary, including
export, import and regeneration where runtime import is supported.
