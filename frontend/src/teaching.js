// IDs stay as strings. Only fields belonging to this action cross the command boundary.
export function teachingCommand(op, p) {
  const fields = (keys) => {
    const body = {};
    for (const key of keys.split(" ")) {
      if (p[key] != null && p[key] !== "") body[key] = String(p[key]);
    }
    return body;
  };
  const send = (path, keys) => ["teaching/" + path, keys ? fields(keys) : {}];
  const id = encodeURIComponent(p.id);
  switch (op) {
    case "correctAttendance":
      return send(
        "entries/" + id + "/correction",
        "revision expected reason feedback",
      );
    case "checkin":
    case "finish":
    case "absent":
      return send(
        "entries/" + id + "/" + op,
        op === "checkin" ? "" : "feedback",
      );
    case "checkinAll":
    case "finishAll":
      return send(
        "slots/" +
          encodeURIComponent(p.slot) +
          (op === "checkinAll" ? "/checkin" : "/finish"),
        op === "finishAll" ? "feedback" : "",
      );
    case "assign": {
      if (!p.slot && !p.child) throw new Error("请选择学员");
      const target = p.slot
        ? "slots/" + encodeURIComponent(p.slot)
        : "learners/" + encodeURIComponent(p.child);
      return send(target + "/assignments", "title details due");
    }
    case "submitTask":
      return send("assignments/" + id + "/submit", "body");
    case "commentTask":
      return send("assignments/" + id + "/comment", "feedback");
    case "record":
      if (!p.child) throw new Error("请选择学员");
      return send(
        "records",
        "child kind body " +
          (p.kind !== "TEST"
            ? "title"
            : p.standard_id
              ? "standard_id result"
              : "title result unit"),
      );
    case "standard":
      return send(
        "standards",
        "region season title unit direction target scale",
      );
    case "deletePhoto":
      return send("records/" + id + "/delete-photo");
    default:
      return null;
  }
}

export function teachingPath(collection, { q = "", type = "" }, cursor) {
  const args = [
    "limit=" + (["standards", "learners"].includes(collection) ? 8 : 20),
  ];
  if (cursor) args.push("cursor=" + encodeURIComponent(cursor));
  if (q.trim()) args.push("q=" + encodeURIComponent(q.trim()));
  if (type)
    args.push(
      (collection === "records" ? "kind=" : "state=") +
        encodeURIComponent(type),
    );
  return "teaching/" + collection + "?" + args.join("&");
}
