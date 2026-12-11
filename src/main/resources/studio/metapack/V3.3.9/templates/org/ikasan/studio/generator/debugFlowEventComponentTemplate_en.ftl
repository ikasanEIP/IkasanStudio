package ${studioPackageTag};

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import org.ikasan.spec.component.transformation.Converter;
import org.ikasan.spec.flow.FlowEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class ${className} implements Converter<FlowEvent<?, ?>, FlowEvent<?, ?>> {
    private static final Logger LOGGER = LoggerFactory.getLogger(${className}.class);
    private static final int MAX_ARRAY_LENGTH = 256;

    @Override
    public final FlowEvent<?, ?> convert(FlowEvent<?, ?> event) {
        EventSnapshot snapshot;
        try {
            snapshot = snapshotEvent(event);
        } catch (RuntimeException unavailable) {
            LOGGER.debug("Flow event snapshot unavailable for {}", unavailable.getClass().getName());
            return event;
        }
        debug(snapshot);
        // Ikasan's full-event converter invoker unwraps this return value exactly once,
        // keeping the original event and its current payload, including a nested FlowEvent payload.
        return event;
    }

    private static EventSnapshot snapshotEvent(FlowEvent<?, ?> event) {
        return new EventSnapshot(snapshotValue(event.getIdentifier()),
                snapshotValue(event.getRelatedIdentifier()), event.getTimestamp(), snapshotValue(event.getPayload()));
    }

    /** Supplies only detached values to the per-probe breakpoint. */
    protected abstract void debug(EventSnapshot snapshot);

    private static ValueSnapshot snapshotValue(Object value) {
        if (value == null) return new ValueSnapshot("null", null, null);
        Class<?> type = value.getClass();
        if (value instanceof String || value instanceof Boolean || value instanceof Character
                || value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof Float || value instanceof Double) {
            return new ValueSnapshot(type.getTypeName(), value, null);
        }
        if (type.isArray() && type.getComponentType().isPrimitive()) {
            int length = Array.getLength(value);
            List<Object> copy = new ArrayList<>(Math.min(length, MAX_ARRAY_LENGTH));
            for (int i = 0; i < Math.min(length, MAX_ARRAY_LENGTH); i++) {
                copy.add(Array.get(value, i));
            }
            return new ValueSnapshot(type.getTypeName(), List.copyOf(copy),
                    length > MAX_ARRAY_LENGTH ? "Snapshot truncated after 256 entries" : null);
        }
        return new ValueSnapshot(type.getTypeName(), null, "Contents unavailable for this type");
    }

    public static final class EventSnapshot {
        private final ValueSnapshot identifier;
        private final ValueSnapshot relatedIdentifier;
        private final long timestamp;
        private final ValueSnapshot payload;

        private EventSnapshot(ValueSnapshot identifier, ValueSnapshot relatedIdentifier,
                              long timestamp, ValueSnapshot payload) {
            this.identifier = identifier;
            this.relatedIdentifier = relatedIdentifier;
            this.timestamp = timestamp;
            this.payload = payload;
        }

        public ValueSnapshot identifier() { return identifier; }
        public ValueSnapshot relatedIdentifier() { return relatedIdentifier; }
        public long timestamp() { return timestamp; }
        public ValueSnapshot payload() { return payload; }
    }

    public static final class ValueSnapshot {
        private final String type;
        private final Object value;
        private final String detail;

        private ValueSnapshot(String type, Object value, String detail) {
            this.type = type;
            this.value = value;
            this.detail = detail;
        }

        public String type() { return type; }
        public Object value() { return value; }
        public String detail() { return detail; }
    }
}
