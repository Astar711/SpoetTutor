package com.sporttutor.resource.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.resource.api.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ResourceReader implements ResourceDirectory {
  private final Store db;
  private final Campuses campuses;

  ResourceReader(Store db, Campuses campuses) {
    this.db = db;
    this.campuses = campuses;
  }

  private static final String VENUES =
      "select v.id,v.name,v.campus,v.active,v.fee,v.capacity,v.opens,v.closes,v.shared,"
      + "v.address,v.revision from resource_venue v where 1=1";

  private String coaches(Actor a, boolean details) {
    boolean payroll = details && (a.is("ADMIN") || a.is("FINANCE")) && a.can("payrollRead");
    return "select c.id,c.grade,c.specialty,c.campus,c.premium,c.active,a.name,c.buffer_minutes"
        + (payroll ? ",c.base,c.rate,c.commission,c.pay_mode,c.revision,c.strict_shift,c.qualified_until" : "")
        + (details && a.root() ? ",c.credentials" : "")
        + " from resource_coach c join member_account a on c.id=a.id where 1=1";
  }

  @Override
  public DirectoryFilter.Page list(Actor a, View view, Long campus, DirectoryFilter filter) {
    a.require("ADMIN", "CAMPUS");
    if (view == View.COACHES) {
      a.require("ADMIN");
      a.demand("payrollRead");
    } else a.demand("scheduleRead");
    if (campus != null) {
      valid(campus > 0, "校区编号无效");
      a.scope(campus);
    }
    if (a.is("CAMPUS")) {
      allow(a.campus() != null);
      campus = a.campus();
    }
    Object[] args = campus == null ? new Object[0] : new Object[] {campus};
    return switch (view) {
      case CAMPUSES -> filter.read(db, "select id,name,address from resource_campus where active=1"
          + (campus == null ? "" : " and id=?"), "id", "concat_ws(' ',name,address)", args);
      case VENUES -> filter.read(db, VENUES + (campus == null ? "" : " and v.campus=?"),
          "v.id", "concat_ws(' ',v.name,v.address,v.id)", args);
      case COACHES -> filter.read(db, coaches(a, true) + (campus == null ? "" : " and c.campus=?"),
          "c.id", "concat_ws(' ',a.name,c.grade,c.specialty)", args);
    };
  }

  @Override
  public java.util.List<Map<String, Object>> campusChoices(Actor actor) {
    actor.require("STUDENT");
    actor.demand("scheduleRead");
    return db.rows("select id,name from resource_campus where active=1 order by id");
  }

  @Override
  public Map<String, Object> snapshot(Actor a, boolean details) {
    var data = new LinkedHashMap<String, Object>();
    boolean site = a.is("CAMPUS");
    if (site) allow(a.campus() != null);
    Object[] args = site ? new Object[] {a.campus()} : new Object[0];
    data.put("campuses", site ? db.rows(
        "select id,name,address from resource_campus where active=1 and id=?", args) : campuses.list());
    data.put("coaches", db.rows(coaches(a, details) + (site ? " and c.campus=?" : ""), args));
    if (!a.is("FINANCE") && a.can("scheduleRead")) {
      String sql = details ? VENUES : "select v.id,v.name,v.campus,v.active,v.fee from resource_venue v where 1=1";
      data.put("venues", db.rows(sql + (site ? " and v.campus=?" : ""), args));
    }
    return data;
  }
}
