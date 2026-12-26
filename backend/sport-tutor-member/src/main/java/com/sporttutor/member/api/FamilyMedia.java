package com.sporttutor.member.api;

/** Teaching implements these operations under the caller's learner lock. */
public interface FamilyMedia {
  void clearPhotos(long child);
  long lastRecord(long child);
}
