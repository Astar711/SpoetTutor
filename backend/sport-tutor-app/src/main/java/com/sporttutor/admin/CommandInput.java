package com.sporttutor.admin;

import com.sporttutor.Commands;
import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Only flat, validated request records enter here. Path values override any client data. */
@Component
public class CommandInput {
  private final Commands commands;
  private final ObjectMapper mapper;

  public CommandInput(Commands commands, ObjectMapper mapper) {
    this.commands = commands;
    this.mapper = mapper;
  }

  public record Result(String id) {}

  public Result send(Actor actor, String key, String op, Record body, Long id, String target) {
    Map<String, String> fields = mapper.convertValue(body, new TypeReference<TreeMap<String, String>>() {});
    fields.values().removeIf(Objects::isNull);
    if (id != null) {
      Fault.valid(id > 0, "编号无效");
      fields.put("id", id.toString());
    }
    if (target != null) fields.put("target", target);
    return new Result(commands.execute(actor, op, new Fields(fields), key));
  }
}
