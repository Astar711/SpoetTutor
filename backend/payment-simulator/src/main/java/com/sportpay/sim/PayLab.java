package com.sportpay.sim;

import com.sportpay.wire.ChannelWire;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class PayLab {
  public static void main(String[] args) {
    SpringApplication.run(PayLab.class, args);
  }

  @Bean
  ChannelWire channel(@Value("${paylab.callback}") String callback, @Value("${paylab.key}") String secret,
                      @Value("${server.address}") String address) {
    if (!address.equals("127.0.0.1")) throw new IllegalStateException("Only local simulation is supported");
    return new ChannelWire(callback, secret);
  }
}
