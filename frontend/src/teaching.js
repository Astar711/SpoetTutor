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

// uni.uploadFile returns a string on some clients. Never display an HTML proxy error.
export function uploadMessage(status, data) {
  if (status === 200) return "图片已保存，刷新后查看";
  if (status === 413) return "请选择不超过 2 MB 的图片";
  if (status === 401) return "登录已失效，请重新登录";
  if (status === 403) return "当前无权为该记录附图";
  if (status === 404) return "记录已不可用，请刷新";
  if (status === 429) return "图片处理繁忙或上传过于频繁，请稍后重试";
  if (status === 503) return "服务暂时不可用，请稍后重试";
  if (status === 400 || status === 409) {
    try {
      const error = typeof data === "string" ? JSON.parse(data) : data;
      if (typeof error?.message === "string" && error.message.trim())
        return error.message;
    } catch {
      // A gateway may respond without the application error envelope.
    }
    return status === 409
      ? "记录已变化，请刷新后重新上传"
      : "请选择有效的 JPG 或 PNG 图片";
  }
  return "上传未成功，请稍后重试";
}
