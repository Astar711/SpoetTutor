package com.sporttutor.member.api;

/** Synchronous registration hook. Implementations participate in the existing account transaction. */
public interface WelcomeCoupons {
  void grant(long uid);
}
