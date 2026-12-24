package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.InvalidRequestException;
import com.hikmetkutuk.sse.app.event.PublishedEvent.Announcement;
import org.jspecify.annotations.Nullable;

/** Body of a new announcement. The text is null when the client leaves it out. */
record AnnouncementRequest(@Nullable String text) {

  static final int MAX_LENGTH = 500;

  /** Fails with {@code 400} when the text is blank or too long. */
  Announcement validAnnouncement() {
    if (text == null || text.isBlank() || text.length() > MAX_LENGTH) {
      throw new InvalidRequestException(
          "text must not be blank and have at most " + MAX_LENGTH + " characters");
    }
    return new Announcement(text);
  }
}
