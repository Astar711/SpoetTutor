package com.sporttutor.member.api;

/** Synchronize login eligibility under the coach resource lock. */
public interface CoachAppointment {
  void setGranted(long uid, boolean expected, boolean desired);
}
