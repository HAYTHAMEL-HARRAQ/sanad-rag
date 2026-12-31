import { texts } from "./texts.js";

const $ = id => document.getElementById(id);
const state = { language: "en", sources: [], running: null };

// ---------------------------------------------------------------- interface language

const t = key => texts[state.language][key];

function setLanguage(language) {
  state.language = language;
  document.documentElement.lang = language;
  document.documentElement.dir = language === "ar" ? "rtl" : "ltr";
  document.querySelectorAll("[data-t]").forEach(node => { node.textContent = t(node.dataset.t); });
  document.querySelectorAll("[data-lang]").forEach(button =>
    button.setAttribute("aria-pressed", button.dataset.lang === language));
  localStorage.setItem("language", language);
  loadDocuments();
}

function firstLanguage() {
  const wanted = localStorage.getItem("language") ?? navigator.language.slice(0, 2);
  return wanted in texts ? wanted : "en";
}

// ---------------------------------------------------------------- asking

async function ask(question) {
  state.running?.abort();
  const running = state.running = new AbortController();
  $("examples").hidden = true;
  $("result").hidden = false;
  $("warning").hidden = true;
  $("asked").textContent = question;
  $("answer").replaceChildren();
  $("sources").replaceChildren();
  $("sources-title").textContent = "";
  $("status").textContent = t("searching");
  $("submit").disabled = true;
  let text = "";
  try {
    const response = await fetch("api/ask/stream", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ question, mode: $("mode").value || null }),
      signal: running.signal,
    });
    if (!response.ok) throw new Error((await response.json()).detail);
    for await (const { event, data } of serverEvents(response.body)) {
      if (event === "sources") {
        showSources(data);
        $("status").textContent = t("reading");
      } else if (event === "text") {
        text += data.text;
        showAnswer(text);
      } else if (event === "answer") {
        finish(data);
      } else if (event === "error") {
        throw new Error(t("modelDown"));
      }
    }
  } catch (error) {
    if (error.name === "AbortError") return;
    $("status").textContent = "";
    showWarning(error.message || t("failed"));
  } finally {
    if (state.running === running) $("submit").disabled = false;
  }
}

async function* serverEvents(body) {
  const reader = body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = "";
  while (true) {
    const { value, done } = await reader.read();
    if (done) return;
    buffer += value;
    const blocks = buffer.split("\n\n");
    buffer = blocks.pop();
    for (const block of blocks) {
      const lines = block.split("\n");
      const event = lines.find(line => line.startsWith("event:"))?.slice(6).trim();
      const data = lines.filter(line => line.startsWith("data:")).map(line => line.slice(5)).join("\n");
      if (event) yield { event, data: JSON.parse(data) };
    }
  }
}

function finish(answer) {
  showAnswer(answer.text);
  showSources(answer.sources);
  $("status").textContent = answer.answered
    ? t("done")((answer.totalMillis / 1000).toFixed(0))
    : t(answer.reason);
  if (answer.unverified.length) showWarning(t("unverified")(answer.unverified.join(", ")));
  const cited = answer.sources.find(source => source.cited);
  if (cited) openSource(cited);
}

function showWarning(message) {
  $("warning").textContent = message;
  $("warning").hidden = false;
}

/** Every [n] becomes a button that opens the page. */
function showAnswer(text) {
  $("answer").replaceChildren(...text.split(/(\[\d+\])/).map(part => {
    const number = Number(part.match(/^\[(\d+)\]$/)?.[1]);
    const source = state.sources.find(candidate => candidate.number === number);
    if (!source) return part;
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = number;
    button.title = where(source);
    button.addEventListener("click", () => openSource(source));
    return button;
  }));
}

function showSources(sources) {
  state.sources = sources;
  $("sources-title").textContent = sources.length ? t("passages") : "";
  $("sources").replaceChildren(...sources.map(source => {
    const item = document.createElement("li");
    item.className = source.cited ? "cited" : "";
    const button = document.createElement("button");
    button.type = "button";
    button.dataset.number = source.number;
    button.append(cell("number", source.number), cell("title", source.title), cell("where", `${t("page")} ${source.passage.page}`),
      cell("extract", source.passage.text.replaceAll("\n", " ").slice(0, 260)));
    button.addEventListener("click", () => openSource(source));
    item.append(button);
    return item;
  }));
}

function cell(className, text) {
  const node = document.createElement("span");
  node.className = className;
  node.textContent = text;
  if (className === "title" || className === "extract") node.dir = "auto";
  return node;
}

// ---------------------------------------------------------------- page viewer

const where = source => `${source.title}, ${t("page")} ${source.passage.page}`;
/** The server draws pages at 110 dots per inch; boxes are in points, 72 per inch. */
const PIXELS_PER_POINT = 110 / 72;

function openSource(source) {
  document.querySelectorAll("#sources button").forEach(button =>
    button.setAttribute("aria-current", Number(button.dataset.number) === source.number));
  openPage(source.passage.documentId, source.title, source.passage.page, source.passage.boxes);
}

function openPage(id, title, page, boxes) {
  const image = $("page-image");
  const url = `api/documents/${encodeURIComponent(id)}`;
  $("viewer-empty").hidden = true;
  $("page").hidden = false;
  $("page-title").textContent = `${title}, ${t("page")} ${page}`;
  $("page-link").href = `${url}/file#page=${page}`;
  $("marks").replaceChildren();
  image.alt = `${title}, ${t("page")} ${page}`;
  image.onload = () => {
    const width = image.naturalWidth / PIXELS_PER_POINT;
    const height = image.naturalHeight / PIXELS_PER_POINT;
    $("marks").replaceChildren(...boxes.map(box => {
      const mark = document.createElement("span");
      mark.style.left = `${100 * box.x / width}%`;
      mark.style.top = `${100 * box.y / height}%`;
      mark.style.width = `${100 * box.width / width}%`;
      mark.style.height = `${100 * box.height / height}%`;
      return mark;
    }));
    if (boxes.length) {
      const sheet = image.closest(".sheet");
      sheet.scrollTop = Math.max(0, boxes[0].y / height * image.clientHeight - 80);
    }
  };
  image.src = `${url}/pages/${page}.png`;
}

// ---------------------------------------------------------------- documents

let polling;

async function loadDocuments() {
  clearTimeout(polling);
  const { uploadsEnabled, documents } = await (await fetch("api/documents")).json();
  $("upload").hidden = !uploadsEnabled;
  $("documents").replaceChildren(...documents.map(documentRow));
  if (documents.some(document => document.status === "INDEXING")) polling = setTimeout(loadDocuments, 2000);
}

function documentRow(info) {
  const row = document.createElement("li");
  const title = document.createElement("button");
  title.type = "button";
  title.dir = "auto";
  title.textContent = info.title;
  title.addEventListener("click", () => openPage(info.id, info.title, 1, []));
  const facts = document.createElement("span");
  facts.className = "facts";
  facts.textContent = info.status === "READY"
    ? [t("pages")(info.pages), info.licence].filter(Boolean).join(", ")
    : t(info.status);
  if (info.uploaded) {
    const remove = document.createElement("button");
    remove.type = "button";
    remove.textContent = t("remove");
    remove.addEventListener("click", async () => {
      await fetch(`api/documents/${encodeURIComponent(info.id)}`, { method: "DELETE" });
      loadDocuments();
    });
    facts.append(" ", remove);
  }
  row.append(title, facts);
  return row;
}

async function upload(file) {
  const body = new FormData();
  body.append("file", file);
  $("upload-message").textContent = t("sending");
  const response = await fetch("api/documents", { method: "POST", body });
  $("upload-message").textContent = response.ok ? t("sent") : (await response.json()).detail ?? t("failed");
  loadDocuments();
}

// ---------------------------------------------------------------- start

$("ask").addEventListener("submit", event => {
  event.preventDefault();
  const question = $("question").value.trim();
  if (question) ask(question);
});
$("question").addEventListener("keydown", event => {
  if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    $("ask").requestSubmit();
  }
});
document.querySelectorAll("#examples button").forEach(button => button.addEventListener("click", () => {
  $("question").value = button.textContent;
  ask(button.textContent);
}));
document.querySelectorAll("[data-lang]").forEach(button =>
  button.addEventListener("click", () => setLanguage(button.dataset.lang)));
$("file").addEventListener("change", event => {
  if (event.target.files[0]) upload(event.target.files[0]);
  event.target.value = "";
});
setLanguage(firstLanguage());
