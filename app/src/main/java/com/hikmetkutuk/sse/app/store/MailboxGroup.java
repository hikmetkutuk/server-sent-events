package com.hikmetkutuk.sse.app.store;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Open mailboxes of one stream. A slow mailbox never holds back the others. */
final class MailboxGroup {

  private final int capacity;
  private final Runnable onEmpty;
  private final Set<Mailbox> mailboxes = ConcurrentHashMap.newKeySet();

  /**
   * @param onEmpty runs after the last open mailbox was closed
   */
  MailboxGroup(int capacity, Runnable onEmpty) {
    this.capacity = capacity;
    this.onEmpty = onEmpty;
  }

  Mailbox open() {
    var mailbox = new Mailbox(capacity, this::close);
    mailboxes.add(mailbox);
    return mailbox;
  }

  /** Must not be called concurrently, so that mailboxes see events in id order. */
  void deliver(StoredEvent event) {
    mailboxes.forEach(mailbox -> mailbox.offer(event));
  }

  private void close(Mailbox mailbox) {
    if (mailboxes.remove(mailbox) && mailboxes.isEmpty()) {
      onEmpty.run();
    }
  }

  int size() {
    return mailboxes.size();
  }
}
