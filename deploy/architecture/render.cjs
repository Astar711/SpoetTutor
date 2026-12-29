// Optional local export. Use the same Playwright and Chrome as the browser suite.
// Never fetch diagram content or send repository paths to a hosted renderer.
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require("../../frontend/node_modules/playwright");
const root = path.resolve(__dirname, "../..");
const read = (name) =>
  fs.readFileSync(path.join(root, name), "utf8").replaceAll("\r\n", "\n");
const escape = (s) =>
  s.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll('"', "&quot;");

async function exportView(page) {
  const md = read("docs/architecture/ADD架构图谱.md");
  const parts = md.split(/<a id="([\w-]+)"><\/a>\n\n## /).slice(1);
  const groups = new Map(
    Array.from(
      md.matchAll(/^\*\*(.+?)\*\*.*?\]\(#([\w-]+)\)/gm),
      ([, label, id]) => [id, label],
    ),
  );
  const index = [],
    views = [];
  if (!parts.length || parts.length % 2) throw Error("Unrecognized ADD view");
  await page.route("**/*", (route) => route.abort());
  await page.addScriptTag({
    path: path.join(
      root,
      "target/v40-tools/node_modules/mermaid/dist/mermaid.min.js",
    ),
  });
  await page.evaluate(() =>
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: "strict",
      htmlLabels: false,
      theme: "base",
      deterministicIds: true,
      deterministicIDSeed: "sporttutor",
      themeVariables: {
        fontFamily: "Microsoft YaHei, sans-serif",
        fontSize: "16px",
        primaryColor: "#e6f6f2",
        primaryBorderColor: "#247b76",
        primaryTextColor: "#103e43",
        lineColor: "#58708a",
        secondaryColor: "#e5eef8",
        tertiaryColor: "#fff4df",
        edgeLabelBackground: "#ffffff",
        noteBkgColor: "#fef2d8",
        actorBkg: "#e8f6f5",
        actorBorder: "#247b76",
        actorTextColor: "#103e43",
        signalColor: "#365474",
        signalTextColor: "#1d3547",
      },
      flowchart: { htmlLabels: false, curve: "basis", padding: 16 },
      sequence: { useMaxWidth: false, actorMargin: 58, mirrorActors: false },
    }),
  );
  for (let i = 0; i < parts.length; i += 2) {
    const id = parts[i],
      [title, note, block, links] = parts[i + 1].trim().split("\n\n");
    if (!block.startsWith("~~~mermaid\n") || !links)
      throw Error("Invalid reading view: " + id);
    const source = block.split("\n").slice(1, -1).join("\n");
    const svg = await page.evaluate(
      async ({ id, source }) => {
        const { svg } = await mermaid.render("model_" + id, source);
        const box = document.createElement("div");
        box.innerHTML = svg;
        const figure = box.querySelector("svg");
        if (
          !figure ||
          figure.querySelector(".error-icon,script") ||
          !figure.viewBox.baseVal.width
        )
          throw Error(id);
        figure.removeAttribute("style");
        figure.setAttribute("width", figure.viewBox.baseVal.width);
        figure.setAttribute("height", figure.viewBox.baseVal.height);
        return figure.outerHTML;
      },
      { id, source },
    );
    const refs = Array.from(
      links.matchAll(/\[([^\]]+)\]\((\.\.\/\.\.\/[^)]+)\)/g),
      ([, label, url]) => {
        if (!fs.existsSync(path.resolve(root, "artifacts/architecture", url)))
          throw Error(url);
        return (
          '<a target="_blank" rel="noopener" href="' +
          escape(encodeURI(url)) +
          '">' +
          escape(label) +
          "</a>"
        );
      },
    );
    const no = String(i / 2 + 1).padStart(2, "0");
    if (groups.has(id)) index.push("<h2>" + escape(groups.get(id)) + "</h2>");
    index.push(
      '<a href="#' + id + '"><span>' + no + "</span>" + escape(title) + "</a>",
    );
    views.push(
      '<section hidden id="' +
        id +
        '"><h1>' +
        escape(title) +
        "</h1><p>" +
        escape(note) +
        "</p><figure>" +
        svg +
        "</figure><footer><b>源码与证据</b>" +
        refs.join("") +
        "</footer></section>",
    );
    console.log("Rendered", id, refs.length - 1, "references");
  }
  const target = path.join(root, "artifacts/architecture");
  fs.mkdirSync(target, { recursive: true });
  const html = read("deploy/architecture/view.html")
    .replace("<!-- index -->", () => index.join("\n"))
    .replace("<!-- views -->", () => views.join("\n"));
  fs.writeFileSync(path.join(target, "SportTutor-ADD.html"), html);
}

(async () => {
  const browser = await chromium.launch({ channel: "chrome", headless: true });
  try {
    await exportView(await browser.newPage());
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
