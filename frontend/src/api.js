export const base = (import.meta.env.VITE_API || "") + "/api/v1/";
export const locked = import.meta.env.VITE_ROLE || "";
let token = uni.getStorageSync("sport-token");
export function session(value) {
  token = value || "";
  if (token) uni.setStorageSync("sport-token", token);
  else uni.removeStorageSync("sport-token");
}
export function headers() {
  const h = { "X-Sport": "1" };
  if (token) h.Authorization = "Bearer " + token;
  return h;
}
export function request(path, data, key) {
  const header = headers();
  if (key) header["Idempotency-Key"] = key;
  return new Promise((resolve, reject) =>
    uni.request({
      url: base + path,
      data,
      method: data ? "POST" : "GET",
      header,
      timeout: 15000,
      success(r) {
        if (r.statusCode === 200) resolve(r.data);
        else {
          const error = new Error(r.data?.message || "请求未成功");
          error.status = r.statusCode;
          error.code = r.data?.code;
          if (r.statusCode >= 500 && r.data?.trace)
            error.message += " · 追踪号 " + r.data.trace;
          reject(error);
        }
      },
      fail() {
        reject(new Error("连接失败，请确认服务状态后重试"));
      },
    }),
  );
}
export const nonce = () =>
  Date.now().toString(36) + "-" + Math.random().toString(36).slice(2);
export function image(id, upload) {
  if (upload)
    uni.chooseImage({
      count: 1,
      sizeType: ["compressed"],
      success(r) {
        uni.uploadFile({
          url: base + "photos/" + id,
          header: headers(),
          name: "file",
          filePath: r.tempFilePaths[0],
          success(result) {
            uni.showToast({
              icon: "none",
              title:
                result.statusCode === 200
                  ? "图片已保存，刷新后查看"
                  : "请选择小于 2 MB 的图片",
            });
          },
          fail() {
            uni.showToast({ title: "上传失败", icon: "none" });
          },
        });
      },
    });
  else
    uni.downloadFile({
      url: base + "photos/" + id,
      header: headers(),
      success(r) {
        if (r.statusCode === 200) uni.previewImage({ urls: [r.tempFilePath] });
      },
    });
}
