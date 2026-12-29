package com.sporttutor.teaching.api;

import com.sporttutor.core.Actor;
import com.sporttutor.member.api.PhotoAuthorization;

/** Server-only handoff between the short preflight and the transactional write. */
public interface TeachingMedia {
  record Upload(long record, long photoRevision, PhotoAuthorization.Snapshot family) {}

  Upload prepare(Actor actor, long record);
  void attach(Actor actor, Upload upload, byte[] encrypted, int keyVersion);
  byte[] read(Actor actor, long record);
  long delete(Actor actor, long record);
}
