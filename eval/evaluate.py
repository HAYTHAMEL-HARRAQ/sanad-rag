#!/usr/bin/env python3
"""Measures a running Sanad server on eval/questions.jsonl. Standard library only.

    python eval/evaluate.py retrieval                      # keyword, semantic and hybrid search
    python eval/evaluate.py answers --mode SEMANTIC        # full answers, needs the LLM
    python eval/evaluate.py report                         # writes docs/results.md from eval/results/

Splits: "dev" was used to choose settings, "test" is only used for the published figures.
"""
from __future__ import annotations

import argparse
import json
import math
import re
import sys
import time
import unicodedata
import urllib.parse
import urllib.request
from pathlib import Path

HERE = Path(__file__).parent
RESULTS = HERE / "results"
TOP_K = 6  # passages given to the LLM, retrieval.top-k in application.yml
MODES = ("KEYWORD", "SEMANTIC", "HYBRID")
LANGUAGES = {"fr": "French", "en": "English", "ar": "Arabic"}


# ---------------------------------------------------------------- scoring

def normalize(text: str) -> str:
    """Lower case, no accents or vowel marks, Western digits, no thousands separators."""
    text = unicodedata.normalize("NFKD", text.lower())
    text = "".join(str(unicodedata.digit(c)) if c.isdigit() and unicodedata.digit(c, None) is not None else c
                   for c in text if not unicodedata.combining(c))
    text = text.replace("’", "'").replace("ـ", "")
    text = re.sub(r"(?<=\d)[\s,.،٬](?=\d{3}(?!\d))", "", text)
    return re.sub(r"\s+", " ", text)


def states(answer: str, alternatives: list[str]) -> bool:
    """True when the answer contains one of the expected wordings as whole words (* = any ending)."""
    for alternative in alternatives:
        pattern = re.escape(normalize(alternative)).replace(r"\*", r"\w*")
        if re.search(rf"(?<![\w.]){pattern}(?!\w)(?!\.\d)", answer):
            return True
    return False


def is_correct(answer: str, facts: list[list[str]]) -> bool:
    text = normalize(re.sub(r"\[\d+]", " ", answer))
    return all(states(text, alternatives) for alternatives in facts)


def is_right_page(question: dict, passage: dict) -> bool:
    return passage["documentId"] == question["document"] and passage["page"] in question["pages"]


def has_answer(question: dict, passage: dict) -> bool:
    """Stricter than the page: the passage contains the sentence that answers the question."""
    return is_right_page(question, passage) and question["evidence"] in re.sub(r"\s+", " ", passage["text"])


def interval(successes: int, total: int) -> tuple[float, float]:
    """95% Wilson interval, honest about small samples."""
    if total == 0:
        return 0.0, 0.0
    z, p = 1.96, successes / total
    centre = p + z * z / (2 * total)
    margin = z * math.sqrt(p * (1 - p) / total + z * z / (4 * total * total))
    return (centre - margin) / (1 + z * z / total), (centre + margin) / (1 + z * z / total)


# ---------------------------------------------------------------- calling the server

def call(url: str, body: dict | None = None) -> dict:
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=600) as response:
        return json.load(response)


def wait_until_ready(server: str) -> None:
    for attempt in range(60):  # the server may still be starting
        try:
            call(f"{server}/actuator/health")
            break
        except OSError:
            time.sleep(1)
    else:
        sys.exit(f"No answer from {server}")
    while True:
        documents = call(f"{server}/api/documents")["documents"]
        failed = [d["title"] for d in documents if d["status"] == "FAILED"]
        if failed:
            sys.exit(f"Not indexed: {failed}")
        if documents and all(d["status"] == "READY" for d in documents):
            return
        time.sleep(1)


def load_questions(split: str) -> list[dict]:
    lines = (HERE / "questions.jsonl").read_text(encoding="utf-8").splitlines()
    questions = [json.loads(line) for line in lines]
    return [q for q in questions if split in ("all", q["split"])]


def evaluate_retrieval(server: str, questions: list[dict], limit: int = 10) -> list[dict]:
    rows = []
    for question in questions:
        row = {k: question.get(k) for k in ("id", "split", "language", "document_language")}
        for mode in MODES:
            query = urllib.parse.urlencode({"q": question["question"], "mode": mode, "limit": limit})
            result = call(f"{server}/api/search?{query}")
            if question["document"]:
                ranks = [i for i, p in enumerate(result["passages"], 1) if has_answer(question, p)]
                row[mode] = ranks[0] if ranks else None
            if mode == "SEMANTIC":
                row["similarity"] = round(result["similarity"], 4)
        rows.append(row)
    return rows


def evaluate_answers(server: str, questions: list[dict], mode: str, name: str, resume: bool) -> list[dict]:
    """Saves after each question, because a run takes about an hour on a processor."""
    rows = load(name) if resume and (RESULTS / f"{name}.jsonl").exists() else []
    known = {row["id"] for row in rows}
    for question in questions:
        if question["id"] in known:
            continue
        answer = call(f"{server}/api/ask", {"question": question["question"], "mode": mode})
        cited = [s["passage"] for s in answer["sources"] if s["cited"]]
        row = {
            "id": question["id"], "split": question["split"], "language": question["language"],
            "document_language": question.get("document_language"), "question": question["question"],
            "answered": answer["answered"], "reason": answer["reason"], "answer": answer["text"],
            "answer_language": answer["language"].lower(),
            "cited": [[p["documentId"], p["page"]] for p in cited],
            "unverified": answer["unverified"], "similarity": answer["similarity"],
            "seconds": round(answer["totalMillis"] / 1000, 1),
        }
        if question["document"]:
            row["retrieved"] = any(has_answer(question, s["passage"]) for s in answer["sources"])
            row["correct"] = answer["answered"] and is_correct(answer["text"], question["facts"])
            row["page_cited"] = answer["answered"] and any(is_right_page(question, p) for p in cited)
            row["only_right_page_cited"] = row["page_cited"] and all(is_right_page(question, p) for p in cited)
        rows.append(row)
        save(name, rows)
        verdict = ("ok" if row["correct"] and row["page_cited"] else "WRONG") if question["document"] else (
            "INVENTED" if row["answered"] else "refused")
        print(f"{len(rows):3}/{len(questions)} {row['id']:7} {verdict:8} {row['seconds']:5}s  {row['answer'][:110]!r}",
              flush=True)
    return rows


# ---------------------------------------------------------------- summaries

def percent(successes: int, total: int) -> str:
    return f"{100 * successes / total:.0f}% ({successes}/{total})" if total else "–"


def with_interval(successes: int, total: int) -> str:
    low, high = interval(successes, total)
    return f"{percent(successes, total)}, 95% CI {abs(100 * low):.0f}–{100 * high:.0f}%"  # abs: no "-0"


def retrieval_table(rows: list[dict]) -> str:
    answerable = [r for r in rows if r["document_language"]]
    same = [r for r in answerable if r["language"] == r["document_language"]]
    cross = [r for r in answerable if r["language"] != r["document_language"]]
    groups = [("All questions", answerable), ("Question and document in the same language", same),
              ("Question in another language than the document", cross)]
    groups += [(f"Questions in {name}", [r for r in answerable if r["language"] == code])
               for code, name in LANGUAGES.items()]
    lines = ["| | Metric | Keyword (BM25) | Embeddings | Hybrid |", "|---|---|---:|---:|---:|"]
    for title, group in groups:
        for k in (1, TOP_K):
            cells = [percent(sum(1 for r in group if r[m] and r[m] <= k), len(group)) for m in MODES]
            lines.append(f"| {title if k == 1 else ''} | answer in top {k} | " + " | ".join(cells) + " |")
    mrr = [f"{sum(1 / r[m] for r in answerable if r[m]) / len(answerable):.2f}" for m in MODES]
    lines.append("| All questions | mean reciprocal rank (top 10) | " + " | ".join(mrr) + " |")
    return "\n".join(lines)


def answer_summary(rows: list[dict]) -> dict[str, tuple[int, int]]:
    answerable = [r for r in rows if r["document_language"]]
    unanswerable = [r for r in rows if not r["document_language"]]
    answered = [r for r in answerable if r["answered"]]

    def count(group, test):
        return sum(1 for r in group if test(r)), len(group)

    return {
        "Correct answer with the right page cited": count(answerable, lambda r: r["correct"] and r["page_cited"]),
        "Correct answer": count(answerable, lambda r: r["correct"]),
        "Refused although the documents have the answer": count(answerable, lambda r: not r["answered"]),
        "Wrong answer given": count(answerable, lambda r: r["answered"] and not r["correct"]),
        "Answers that cite the right page": count(answered, lambda r: r["page_cited"]),
        "Answers that cite nothing but the right page": count(answered, lambda r: r["only_right_page_cited"]),
        "Refused when the documents have no answer": count(unanswerable, lambda r: not r["answered"]),
    }


def answers_table(runs: dict[str, list[dict]]) -> str:
    names = {"KEYWORD": "Keyword (BM25)", "SEMANTIC": "Embeddings", "HYBRID": "Hybrid"}
    summaries = {mode: answer_summary(rows) for mode, rows in runs.items()}
    lines = ["| | " + " | ".join(names[m] for m in runs) + " |", "|---|" + "---:|" * len(runs)]
    for metric in next(iter(summaries.values())):
        lines.append(f"| {metric} | " + " | ".join(with_interval(*summaries[m][metric]) for m in runs) + " |")
    return "\n".join(lines)


def save(name: str, rows: list[dict]) -> None:
    RESULTS.mkdir(exist_ok=True)
    text = "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows)
    (RESULTS / f"{name}.jsonl").write_text(text, encoding="utf-8")


def load(name: str) -> list[dict]:
    return [json.loads(line) for line in (RESULTS / f"{name}.jsonl").read_text(encoding="utf-8").splitlines()]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("what", choices=("retrieval", "answers", "report"))
    parser.add_argument("--server", default="http://localhost:8080")
    parser.add_argument("--split", choices=("dev", "test", "all"), default="test")
    parser.add_argument("--mode", choices=MODES, default="SEMANTIC")
    parser.add_argument("--name", help="name of the result file, default <what>-<mode>-<split>")
    parser.add_argument("--resume", action="store_true", help="answers: go on after an interrupted run")
    parser.add_argument("--min-recall", type=float, help="fail when the answer is in the top passages less often (used in CI)")
    args = parser.parse_args()

    if args.what == "report":
        write_report()
        return
    wait_until_ready(args.server)
    questions = load_questions(args.split)
    if args.what == "retrieval":
        rows = evaluate_retrieval(args.server, questions)
        save(args.name or f"retrieval-{args.split}", rows)
        print(retrieval_table(rows))
        answerable = [r for r in rows if r["document_language"]]
        recall = sum(1 for r in answerable if r["SEMANTIC"] and r["SEMANTIC"] <= TOP_K) / len(answerable)
        if args.min_recall and recall < args.min_recall:
            sys.exit(f"The answer is in the top {TOP_K} passages for {recall:.0%}, expected at least {args.min_recall:.0%}")
    else:
        name = args.name or f"answers-{args.mode.lower()}-{args.split}"
        rows = evaluate_answers(args.server, questions, args.mode, name, args.resume)
        print(answers_table({args.mode: rows}))


def write_report() -> None:
    parts = ["# Results on the test split", "",
             "Generated by `python eval/evaluate.py report` from the raw answers in `eval/results/`.", "",
             "## Search", "", retrieval_table(load("retrieval-test")), ""]
    runs = {m: load(f"answers-{m.lower()}-test") for m in MODES if (RESULTS / f"answers-{m.lower()}-test.jsonl").exists()}
    if runs:
        parts += ["## Answers", "", answers_table(runs), ""]
        for mode, rows in runs.items():
            parts += [f"### {mode.capitalize()} by language", ""]
            parts += ["| Question in | Correct, right page cited | Refused when there is no answer | Median time |",
                      "|---|---:|---:|---:|"]
            for code, name in LANGUAGES.items():
                group = [r for r in rows if r["language"] == code]
                summary = answer_summary(group)
                times = sorted(r["seconds"] for r in group)
                parts.append(f"| {name} | {percent(*summary['Correct answer with the right page cited'])} | "
                             f"{percent(*summary['Refused when the documents have no answer'])} | "
                             f"{times[len(times) // 2]:.0f} s |")
            parts.append("")
    path = HERE.parent / "docs" / "results.md"
    path.parent.mkdir(exist_ok=True)
    path.write_text("\n".join(parts), encoding="utf-8")
    print(f"Wrote {path}")


if __name__ == "__main__":
    main()
