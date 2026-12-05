# Online server (Kaggle)

The app's online mode talks to TinyVLM-BD running on a free Kaggle T4 GPU. Notebook
[`11-tinyvlm-bd-online-server.ipynb`](../notebooks/11-tinyvlm-bd-online-server.ipynb) starts
`llama-server` (llama.cpp, CUDA) and makes it public through **ngrok** with a fixed URL, so the
app does not need to change between runs.

```
Android app  ──HTTPS──►  ngrok (fixed URL)  ──►  llama-server on Kaggle T4
                          Bearer API key          Q8_0 model + mmproj, 2 slots × 8192 context
```

Measured: about 29–34 tokens/s, about 1 s for a short answer, 6.3 GB GPU memory.

## First run: setup (once, about 35 min)

1. Upload the notebook to Kaggle. Settings: **GPU T4**, **Internet ON**.
2. Add secrets (*Add-ons → Secrets*) and tick them for this notebook:
   - `NGROK_AUTHTOKEN`: from [dashboard.ngrok.com](https://dashboard.ngrok.com) → *Your Authtoken*
   - `TINYVLM_API_KEY`: any password; the app must use the same one
   - `NGROK_DOMAIN` (optional): a specific domain from your ngrok dashboard
3. **Save Version → Save & Run All**. This downloads the model from Hugging Face, converts it to
   Q8_0 and builds `llama-server`. The results are saved in the notebook output.

## Every later run: serve

1. In the notebook, **Add Input → Notebook output →** this notebook's own output (from setup).
2. **Save Version → Save & Run All**. The server is ready in about 1–2 minutes and runs for about
   11.5 hours.
3. The log prints the public URL. With a free ngrok account the URL is the same every time.

## Connect the app

In the app: *Settings → Server URL* and *API key* → **Save & connect**
(or set them in `engine/ServerConfig.kt` before building; see [app/README.md](../app/README.md)).

## Troubleshooting

| Problem | Fix |
|---|---|
| `ERR_NGROK_334` (endpoint already online) | Another session uses the same ngrok URL. Stop the other running notebook (Kaggle → *Your Work*) or stop the old agent in the ngrok dashboard, then run again. Only one notebook can use the free URL at a time. |
| `HF_TOKEN` / secret not found | Tick the secret for this notebook under *Add-ons → Secrets*. |
| App shows "Offline" | Check the notebook is still running and the URL and API key in the app match. |

## API

```http
POST /completion
Authorization: Bearer <API key>
Content-Type: application/json

{
  "prompt": {
    "prompt_string": "<start_of_turn>user\n\n\n<__media__>\n\n{question}<end_of_turn>\n<start_of_turn>model\n",
    "multimodal_data": ["<base64 JPEG, 768x768>"]
  },
  "n_probs": 1,
  "cache_prompt": true,
  "stream": true
}
```

`GET /health` returns `{"status":"ok"}` when the server is ready.
