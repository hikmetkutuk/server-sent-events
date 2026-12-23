package com.hikmetkutuk.sse.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Entry point of the live order tracking demo built on Server-Sent Events. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ServerSentEventsApplication {

  static void main(String[] args) {
    SpringApplication.run(ServerSentEventsApplication.class, args);
  }
}
