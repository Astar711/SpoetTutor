package com.sporttutor.resource.api;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface Campuses {
  record Campus(String id, String name, String address) {}

  @Select("select cast(id as char) id,name,address from resource_campus where active=1 order by id")
  List<Campus> list();
}
