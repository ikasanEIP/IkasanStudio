Use the reviewed inventory to implement one component in the complete VdiExampleIkasan5 starter pack or the existing private V5 pack.
Use API 6 `paletteGroup` for internal components, preserving the original component keys and pack ID.
Read schemas, GENERATION_RULES.md and the released V5 baseline templates. Use only known
metadata fields. Construct the actual shared class using a supported factory/constructor/template;
do not assume a standard Ikasan builder instantiates a subclass. Keep business implementation in
its existing internal library, and add the correct generated-application Maven dependency separately
from the authoring test dependency. Use synthetic fixtures. Mark unsupported wiring/types explicitly.
For a separate checkout, follow HANDOVER.md and run its own Maven clean verify with the kit's
writable pack repository. Use verify.py --build-only solely for edits inside the kit's starter.
Run the representative application test and preserve its business assertions.
