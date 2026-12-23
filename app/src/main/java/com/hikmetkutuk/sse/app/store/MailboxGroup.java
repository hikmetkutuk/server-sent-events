package com.hikmetkutuk.sse.app.store;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Open mailboxes of one stream. A slow mailbox never holds back the others. */
final class MailboxGroup {

  private final int capacity;
  private final Set<Mailbox> mailboxes = ConcurrentHashMap.newKeySet();

  MailboxGroup(int capacity) {
    this.capacity = capacity;
  }

  Mailbox open() {
    var mailbox = new Mailbox(capacity, mailboxes::remove);
    mailboxes.add(mailbox);
    return mailbox;
  }

  /** Must not be called concurrently, so that mailboxes see events in id order. */
  void deliver(StoredEvent event) {
    mailboxes.forEach(mailbox -> mailbox.offer(event));
  }

  int size() {
    return mailboxes.size();
  }
}
