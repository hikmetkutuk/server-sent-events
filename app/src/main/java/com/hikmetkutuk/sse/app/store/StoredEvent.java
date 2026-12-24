package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;

/**
 * An event with its id. The payload is serialized once, not once per subscriber.
 *
 * @param last whether the event ends its stream
 */
public record StoredEvent(EventId id, String eventName, String payload, boolean last) {}
