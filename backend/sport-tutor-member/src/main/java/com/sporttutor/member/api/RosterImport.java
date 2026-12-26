package com.sporttutor.member.api;

import com.sporttutor.core.*;
import java.util.List;

public interface RosterImport {
  record Row(int line, String name, String status) {}
  List<Row> preview(Actor actor, Fields fields);
  long apply(Actor actor, Fields fields);
}
