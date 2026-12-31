# How the results were measured

The figures are in [results.md](results.md). The raw answers behind them, question by question, are in
[`eval/results/`](../eval/results).

## The test set

[`eval/questions.jsonl`](../eval/questions.jsonl) has 120 questions, 40 in each language.

- **90 can be answered** from the documents. In each language, 18 questions are about documents in the same language and
  12 about documents in the two others.
- **30 can't be answered.** Most are close to the documents on purpose: how many unused vacation days carry over, the first
  risk of the 2021 edition when only the 2017 one is there. A few are general knowledge ("What is the capital
  of Australia?"), to check that the model does not answer from memory.

The questions were drafted with an AI assistant from the text of the pages. Each answerable question comes with the sentence that
answers it, copied word for word, and a script looked that sentence up in the documents to find its page. Each one also
lists the facts that a right answer must state, for example `72`, with accepted wordings in the language of the question.

**Dev and test.** 30 questions (20 answerable, 10 not) were used to choose the settings. The other 90 were run after the
settings were frozen, and only those are published.

## What was chosen on the dev questions

| Setting | Tried | Kept | Why |
|---|---|---|---|
| Search mode | keywords, embeddings, hybrid with keyword weights from 0.05 to 1 | embeddings | Every keyword weight gave the same or a lower mean reciprocal rank. |
| Passage size | 900 and 600 characters | 600 | Shorter prompts are faster, and long passages buried single facts. |
| Where a passage ends | at 600 characters; at a paragraph gap after 300 | paragraph gap | A password rule was buried after the end of another paragraph and search missed it. Finding it cost some first places: the mean reciprocal rank on dev went from 0.83 to 0.76. |
| Passages given to the LLM | 5, 6 | 6 | Passages became shorter, so six cost about the same as five before. |
| Lowest similarity | | 0.45 | Under the lowest similarity of an answerable dev question (0.53). |
| Prompt | two versions | second | The first let the model write "it is not specified" with a citation, which reads like an answer. |

## What is counted

- **Answer in top k**: one of the first k passages contains the sentence that answers the question.
- **Correct answer**: the answer states every expected fact. This is checked by a script on the text, not by another LLM.
- **Right page cited**: one of the cited passages is on the page of that sentence.
- **Refused**: the reply is "I don't know", because no passage was close, the model found no answer, or it cited nothing.

The intervals are 95% Wilson intervals. With 70 answerable and 20 unanswerable test questions they are wide, so a difference of a
few points between two columns means nothing.

The 90 answers obtained with embeddings were then read one by one against the source sentences by the AI assistant that helped build this project. No
verdict of the script was changed. Two are worth knowing: `ar-10` gives the right answer but cites another page, so it does not count as
right, and the only unanswerable question that was not refused (`ar-x10`) got "the documents do not say" with a citation, not an invented fact. No person has
reviewed the answers yet.

## Conditions

| | |
|---|---|
| Embeddings | Qwen3-Embedding 0.6B, 8-bit GGUF |
| LLM | Qwen3 4B Instruct 2507, 4-bit GGUF, temperature 0 |
| Model server | llama.cpp b7300 |
| Machine | 4 cores of an Intel Xeon cloud server, 15 GB of memory, no GPU |

Both files come from Docker's model catalogue; `scripts/get-models.sh` downloads the same ones and checks their checksums.

## Run it again

```bash
python3 eval/evaluate.py retrieval --split test
python3 eval/evaluate.py answers --split test --mode SEMANTIC     # about an hour on 4 cores
python3 eval/evaluate.py answers --split test --mode KEYWORD
python3 eval/evaluate.py report
```
