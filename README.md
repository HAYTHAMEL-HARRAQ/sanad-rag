<img src="docs/animation.svg" width="100%" alt="A question in Arabic is answered from a line marked on a French page; a second question is not covered by the documents, so the answer is: I don't know.">

# Sanad: answers from company documents, with the page to prove it

Sanad (سند, Arabic for a supporting reference) answers questions about a set of PDFs. Ask in French, English
or Arabic, whatever language the document is in. Every answer cites the document and the page, and the page
opens next to it with the passage marked. When the documents don't have the answer, it says "I don't know".

It is a retrieval-augmented generation (RAG) system in **Java 21, Spring Boot 3 and Spring AI**, with Lucene for the
embeddings and two open models that run on a laptop processor: no GPU, no paid API, no document leaves the machine.

![A question in Arabic answered from a French guide](docs/img/answer_arabic_question_french_page.png)

## Results

Measured on 90 test questions that were not used to choose any setting: 70 with an answer in the documents, 20 without.
The only difference between the two columns is the search in front of the same LLM.

| | Keyword search (BM25) | Embeddings |
|---|---:|---:|
| **Right answer, right page cited** | 49% (34/70) | **90% (63/70)** |
| ... when the question and the document are in the same language | 81% (34/42) | 90% (38/42) |
| ... when they are in different languages | 0% (0/28) | 89% (25/28) |
| Wrong answer given | 3% (2/70) | 3% (2/70) |
| "I don't know" although the answer is there | 44% (31/70) | 6% (4/70) |
| "I don't know" when the documents have no answer | 100% (20/20) | 95% (19/20) |
| Search alone: answer in the six passages found | 50% (35/70) | 90% (63/70) |

Keyword search can't match words across languages, so most of the gap comes from there. Inside one language it is a serious rival.

With embeddings, all 63 questions whose passage was found were answered right with the right page. The seven failures are all
passages that the search missed, so better search is the next thing to work on. Every table, with confidence intervals and the hybrid
search, is in [docs/results.md](docs/results.md). [docs/evaluation.md](docs/evaluation.md) explains how it was measured.

## How it works

```mermaid
flowchart LR
    P[PDF] --> R[Read each page<br/>PDFBox + Arabic repair]
    R --> C[Passages of about 600 characters,<br/>never across two pages]
    C --> E[Qwen3-Embedding 0.6B]
    E --> L[(Lucene<br/>vectors + BM25)]
    Q[Question] --> E2[Embedding of the question] --> L
    L --> G{Close enough?}
    G -->|no| N[I don't know]
    G -->|6 passages| M[Qwen3 4B<br/>answers with n marks]
    M --> K{Cites a passage?}
    K -->|no| N
    K -->|yes| A[Answer + document + page]
```

1. **Reading**: PDFBox extracts each line with its position. Pages in Arabic are rebuilt from the glyph positions,
   because the usual extraction damages them (next section).
2. **Passages**: a passage never crosses a page, so its citation is always exact. It ends at a gap between two paragraphs
   when there is one. The document title is embedded with it. Headers and footers repeated on most pages are dropped.
3. **Search**: the question and the passages are compared by cosine similarity. The same Lucene index also holds a BM25
   index with French, English and Arabic stemming: that is the keyword baseline, and one half of the hybrid mode.
4. **Answer**: the LLM gets the six closest passages, numbered, and must cite them or reply with a refusal keyword.
5. **Checks**: marks that point to no passage are removed. An answer without a citation is not shown. Numbers in the answer that
   are missing from the cited passage raise a warning.

### Arabic PDFs needed their own reader

Two things broke the Arabic documents with standard extraction, and neither is visible until you read the text:

| Problem | Extracted | Repaired |
|---|---|---|
| In justified lines, PDFBox reorders word by word, so the sentence comes out backwards | `الويب /تطبيقات الهواتف ( خلال من تتم التي` | `التي تتم من خلال ( الهواتف /تطبيقات الويب` |
| The font of the ASVS maps the letter jeem to another letter | `وىود` | `وجود` |

`RtlLine` puts the glyphs back in reading order and keeps Latin words and numbers in theirs. `ArabicRepair` fixes letters
with rules that only touch impossible spellings: for example, an alef maqsura can't stand in the middle of a word.

### Why these choices

- **Java and Spring AI rather than Python**: this is the stack of the internal tools it would sit next to in many companies, and Spring AI
  talks to any server with the OpenAI API, so the model can be changed in configuration.
- **Lucene rather than a vector database**: keyword and vector search in one embedded index, with real Arabic and French
  analysers, and no extra server to run for a few thousand passages.
- **Embeddings alone by default, not hybrid**: hybrid was about as good inside one language and worse across languages. The figures are in [docs/evaluation.md](docs/evaluation.md).

## Run it

You need about 9 GB of free memory and 3 GB of disk for the models.

```bash
scripts/get-models.sh          # once: downloads the two models, checks their checksums
docker compose up --build      # http://localhost:8080
```

Without Docker, with Java 21, Maven and [llama.cpp](https://github.com/ggml-org/llama.cpp/releases):

```bash
llama-server -m models/qwen3-embedding-0.6b-q8_0.gguf --embedding --pooling last -c 8192 -ub 2048 -np 4 --port 8082
llama-server -m models/qwen3-4b-instruct-2507-q4_K_M.gguf -c 8192 -np 1 --cache-ram 512 --port 8081
mvn spring-boot:run
```

The sample documents are ready at once, because their embeddings are in `corpus/embeddings.bin`. To use your own, add a PDF
in the web page or put files in `corpus/pdf/`.

Any server with the OpenAI API works in place of llama.cpp. Set `SANAD_LLM_URL`, `SANAD_LLM_MODEL`,
`SANAD_EMBEDDING_URL` and `SANAD_EMBEDDING_MODEL`. Another embedding model also needs its own `query-prefix` and
`min-similarity` in `application.yml`, and new measurements.

There is no login. The server listens on this machine only, and should stay there until authentication is added.

### API

| Method | Path | What it does |
|---|---|---|
| `POST` | `/api/ask` | `{"question": "...", "mode": "SEMANTIC"}`: the answer, its sources with page and position, and the reason of a refusal. |
| `POST` | `/api/ask/stream` | The same as server-sent events: `sources`, `text` pieces, then `answer`. |
| `GET` | `/api/search?q=&mode=&limit=` | Search alone. Modes: `KEYWORD`, `SEMANTIC`, `HYBRID`. |
| `GET` `POST` | `/api/documents` | List the documents, or add a PDF (multipart `file`). |
| `DELETE` | `/api/documents/{id}` | Remove an uploaded document. |
| `GET` | `/api/documents/{id}/pages/{n}.png` | A page as an image. |
| `GET` | `/actuator/health` | Health check. |

## Documents

Six public documents, 223 pages. Each exists here in one language only, so there is a single right page to find.

| Document | Language | Pages | Licence |
|---|---|---:|---|
| [Clef Employee Handbook](https://github.com/clef/handbook) | English | 30 | CC0 1.0 |
| [OWASP Top 10 - 2017](https://github.com/OWASP/Top10) | English | 25 | CC BY-SA 4.0 |
| [CNIL, Guide RGPD de l'équipe de développement](https://github.com/LINCnil/Guide-RGPD-du-developpeur) | French | 47 | Licence Ouverte 2.0 |
| [Politique de contribution aux logiciels libres de l'État](https://github.com/DISIC/politique-de-contribution-open-source) | French | 16 | Licence Ouverte 2.0 |
| [OWASP ASVS 4.0.3](https://github.com/OWASP/ASVS) | Arabic | 71 | CC BY-SA 4.0 |
| [OWASP API Security Top 10 2019](https://github.com/OWASP/API-Security) | Arabic | 34 | CC BY-SA 4.0 |

The OWASP files are the official PDFs, unchanged. The other three are published as Markdown and were converted to PDF by
`scripts/build_corpus.sh`, which pins the exact versions. The wording is unchanged, but images are left out. Some of these documents are
no longer current (the OWASP Top 10 has newer editions): they are here to test the system, not to give security or legal advice.

## Tests

`mvn verify` runs 49 tests: Arabic reading on the real PDFs, passages, search in three languages, citations, and the API with
stand-ins for the two models. CI also runs the search measurements on the 90 test questions with the stored embeddings,
and fails if the answer is in the top six passages for less than 80% of them.

## Project layout

```
src/main/java/dev/sanad/
  ingest/     PDF reading, right-to-left lines, Arabic repair, passages, language detection
  embed/      embeddings and their cache
  search/     Lucene index: keyword, semantic and hybrid search
  answer/     prompt, citations and their checks, refusals
  library/    documents and indexing
  web/        REST API and page images
src/main/resources/static/   web page in French, English and Arabic, no build step
eval/         questions, measurement script, raw results
corpus/       documents, their sources, stored embeddings
```

## Limits

- **Small test**: 90 questions on six documents. The 95% interval around 90% goes from 81% to 95%, and other documents will give other
  figures. The questions were drafted with an AI assistant and no second person has checked them.
- **Arabic is the weakest language**: 20 of 24 right, against 20 of 23 in French and 23 of 23 in English. A few letters of the ASVS are still
  read wrong, such as آ as م. In a trial with a new one-page English PDF, a question in English was answered, but the same question in
  Arabic was refused, although the search had found the passage.
- **Not measured**: many users at once, large collections, scanned PDFs (there is no OCR, so they are refused), questions that need several
  documents, and follow-up questions, which the page does not support.
- **Speed**: about 25 seconds per answer on 4 processor cores, up to a minute for Arabic passages. A GPU or a hosted model
  would be faster; neither was tested.
- **A right page is not a proof**: the model can still misread it. This is why the page opens next to the answer.

## Licence

The code is under the MIT licence. The documents in `corpus/pdf/` keep their own licences, listed above. The font
IBM Plex Sans Arabic is under the SIL Open Font License. The models, Qwen3-Embedding 0.6B and Qwen3 4B, are under Apache 2.0 and are
not part of this repository.
