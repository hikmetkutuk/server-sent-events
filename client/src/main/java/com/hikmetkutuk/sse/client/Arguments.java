package com.hikmetkutuk.sse.client;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * The command line.
 *
 * @param slow whether to read slower than a busy stream sends
 */
record Arguments(URI url, boolean slow) {

  private static final String SLOW_OPTION = "--slow";

  static Arguments parse(String... args) {
    var rest = new ArrayList<>(List.of(args));
    boolean slow = rest.remove(SLOW_OPTION);
    if (rest.size() != 1) {
      throw new IllegalArgumentException("expected exactly one URL");
    }
    return new Arguments(httpUrl(rest.getFirst()), slow);
  }

  private static URI httpUrl(String text) {
    var url = URI.create(text);
    var scheme = url.getScheme();
    if (url.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))) {
      throw new IllegalArgumentException("not an HTTP URL: " + text);
    }
    return url;
  }
}
