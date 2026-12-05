# Notebooks

All notebooks run on **Kaggle** (GPU T4 ×2, Internet ON). Run them in order; each one uses the
output of the previous one as an input (Kaggle → *Add Input* → *Notebook output*).

| # | Notebook | What it does | Input | Output |
|---|---|---|---|---|
| 03 | `03-....ipynb` | Collects and cleans data from nine sources, builds train/val/test splits | Source datasets | `final_dataset_v3` (30,399 examples) |
| 04 | `04-....ipynb` | <!-- fill --> | | |
| 05 | `05-....ipynb` | <!-- fill --> | | |
| 06 | `06-....ipynb` | <!-- fill --> | | |
| 07 | `07-....ipynb` | Evaluation on the test split | NB06 adapter | `predictions_full.jsonl`, metrics |
| 08 | `08-....ipynb` | Stage-2 training and merging the adapter into the base model | | `merged_fp16/` |
| 09 | `09-tinyvlm-bd-gguf-for-phone.ipynb` | Converts the merged model to GGUF (Q4_K_M + mmproj f16) and checks quality against NB07 | NB03, NB07, NB08 | `tinyvlm_gguf/` |
| 10 | `10-tinyvlm-bd-upload-to-hf.ipynb` | Uploads the GGUF files to Hugging Face and tests the download | NB09 | HF repo `sabbir00009/tinyvlm-bd-gguf` |
| 11 | `11-tinyvlm-bd-online-server.ipynb` | Runs the model as an online server for the app | — | Server URL (see [server/README.md](../server/README.md)) |

## Kaggle secrets

Add these under *Add-ons → Secrets* and tick them for the notebook that needs them:

| Secret | Used by | Purpose |
|---|---|---|
| `HF_TOKEN` | NB09, NB10 | Hugging Face access |
| `NGROK_AUTHTOKEN` | NB11 | Fixed public URL for the server |
| `TINYVLM_API_KEY` | NB11 | Password the app sends to the server |

Never print secrets in a cell, and clear outputs before committing a notebook.

## Training setup (summary)

- Base model: Gemma 3n E4B
- Method: QLoRA (4-bit base, frozen; LoRA adapters trained, < 1% of parameters)
- Data: 30,399 examples from nine sources
- Hardware: Kaggle T4 GPU, about 13.5 hours in total
- Prompt format (Gemma chat template):
  ```
  <start_of_turn>user\n\n\n<__media__>\n\n{question}<end_of_turn>\n<start_of_turn>model\n
  ```

## Python packages

See [`requirements.txt`](../requirements.txt). Kaggle already has most of them; each notebook
installs the rest in its first cell.
