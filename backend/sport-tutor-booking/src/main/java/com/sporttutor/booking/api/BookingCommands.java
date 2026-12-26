package com.sporttutor.booking.api;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;

/** Single dispatch point shared by the HTTP adapter and the original command endpoint. */
public interface BookingCommands {
  long apply(Actor actor, String operation, Fields input);
}
