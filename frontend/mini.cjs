const mode = process.argv[2];
if (!["student", "coach"].includes(mode)) throw Error("Unknown app");
const res = require("node:child_process").spawnSync(
  process.execPath,
  [
    "node_modules/@dcloudio/vite-plugin-uni/bin/uni.js",
    "build",
    "-p",
    "mp-weixin",
    "--mode",
    mode,
  ],
  {
    stdio: "inherit",
    env: {
      ...process.env,
      UNI_OUTPUT_DIR: require("node:path").resolve("dist/build", mode),
    },
  },
);
process.exit(res.status ?? 1);
