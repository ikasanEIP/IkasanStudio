# Spring JMS Consumer

## Overview

This event-driven JMS consumer connects to vendor-specific brokers such as ActiveMQ, HornetQ and IBM MQ. Add the libraries required by the selected broker to the integration module.

## Configuration options

| Property | Meaning |
| --- | --- |
| `destinationJndiName` | Destination(Topic/Queue) name, which could refer as well to JNDI name. |
| `connectionFactoryName` | The JNDI name the ConnectionFactory is registered under, looked up via the connectionFactoryJndiProperty* settings below. Default('ConnectionFactory') matches the fixed name ActiveMQ's embedded broker auto-binds its connection factory under - only change this if you're pointing at a different/remote broker or JNDI provider that registers it under another name. |
| `autoContentConversion` | Default: false. Extracts the content of the JMS message and present this to the next component (true); or leave as a JMS message payload (false). This option can save extracting the JMS message body in subsequent components if it is only the JMS content that is of interest. For instance, you are not interested in the JMS headers. |
| `trustedObjectPackages` | ActiveMQ Classic ObjectMessage only: enter explicit comma-separated Java package names, not class names. Leave empty for other messages. Keep auto content conversion off when using ObjectMessage To Object; regenerate and restart. Custom factories configure their own trust. |
| `messageProvider` | Provide the classname that overrides and implements the default MessageProvider interface (a lifecycle contract - start()/stop()/isRunning() - for the underlying Spring message listener container, not a source of message payloads despite the name). The default, built automatically from the connection/destination/session properties above, is org.ikasan.component.endpoint.jms.spring.listener.ArjunaIkasanMessageListenerContainer. There are no other built-in implementations to wire in - overriding this replaces the whole listener container, including how it connects and listens, so only do so if you need to plug in your own container implementation. |

## Detailed configuration

### trustedObjectPackages

**Receiving a Java object such as Order?** ActiveMQ must be told which Java packages it may read from JMS ObjectMessage bodies. Enter the package, for example `org.example.cat.domain` (not the Order class name). Separate additional packages with commas.

Leave empty for text, JSON, XML or byte messages. This adds to the default trusted packages; it does not allow all packages. It does not change the message type or create an Order object.

For an ObjectMessage-to-Object converter, keep auto content conversion off on the consumer. Regenerate and restart the module after changing this setting. Uses standard ActiveMQ Classic JNDI, or a directly supplied ActiveMQ connection factory. For a custom JNDI properties map/provider or a wrapped factory, configure trust in that custom factory instead.

## JMS object messages

For ActiveMQ Classic ObjectMessage, configure only the explicit package of the actual Serializable object (for example org.example.domain), not the class name. Leave the setting empty for text, JSON, XML or bytes. Compatible classes must be on both applications’ classpaths. A supplied custom JNDI/provider or wrapped factory must configure its own trust; Studio does not add blanket trust. Apply changes, regenerate and restart. Keep consumer autoContentConversion off when using the JMS Object Message To Object Converter.

## Local testing

Select the component's harness override if using the private test destination. You still need a configured, running JMS broker; Studio does not start one. Verify actual message delivery and payload type on the receiving side.

## Runtime API

This pack uses `jakarta.jms` for JMS.
