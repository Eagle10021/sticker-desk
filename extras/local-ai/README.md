# Sticker Chat: a language model on the R51

`shell/chat.py` is a chat window for small models run by llama.cpp on the laptop itself. It can also use
the models of a llama.cpp server elsewhere (over Tailscale, for example).

## Speed on the R51 (Pentium M 1.7 GHz, one core, SSE2 only)

Tokens per second, `llama-bench`, after `sse2.patch`:

| Model | File | Reading the prompt | Writing |
|---|---|---|---|
| SmolLM2 135M Instruct | Q8_0, 145 MB | 8.1 | 5.9 |
| SmolLM2 360M Instruct | Q8_0, 386 MB | 2.8 | 2.2 |
| Qwen2.5 0.5B Instruct | Q8_0, 676 MB | 2.4 | 1.6 |
| SmolLM2 360M Instruct | Q4_K_M, 271 MB | 0.9 | 0.7 |

Use Q8_0 files: llama.cpp has no SSE2 code for the K-quants, so they run three times slower. Without
the patch the 135M model reads at 6.7 and writes at 5.2. The time goes to the q8_0 dot product (80-88%
in `perf`); after the patch it is limited by memory speed. The 855GM graphics cannot help: it has no
programmable shaders.

## Building

    ./make-patch.py <llama.cpp checkout>      # writes sse2.patch (already in the repo)
    ./build-llama.sh <llama.cpp checkout>     # i386 Debian 13 in Docker, -march=pentium-m
    EXTRA_FLAGS=-DGGML_SSE2_LOADL ./build-llama.sh <checkout> <out>   # 8-byte loads: writes ~5% faster

`sse2.patch` turns on ggml's SSE vector code for SSE2 (with a horizontal sum that needs no SSE3) and adds
an SSE2 q8_0 dot product. Tested with llama.cpp from 2026-11-26.

## Installing

    mkdir -p ~/.local/share/sticker-chat/models
    cp llama-server ~/.local/share/sticker-chat/
    cp *.gguf ~/.local/share/sticker-chat/models/
    sudo install -m 755 shell/chat.py /usr/local/share/sticker-desk/
    sudo cp overlay/usr/local/share/applications/sticker-chat.desktop /usr/local/share/applications/

Models came from bartowski's GGUF repositories on Hugging Face.

## What it does

- The model is loaded when the window opens and unloaded when it closes; **Unload** frees it sooner.
  The server dies with the window even if the window is killed.
- Questions about the laptop (battery, heat, memory, disk, Wi-Fi, CPU...) get the matching facts read
  from `/proc` and `/sys`; **Web** adds the top three SearXNG results. The model gets them before the
  question, and a fold-out under the reply shows them, since small models often get them wrong.
- `~/.config/sticker-chat/settings.json` (mode 600):

      {"search": "http://phrolova:8080",
       "remote": {"name": "Shorekeeper", "url": "http://100.x.y.z:8090", "key": "..."}}

  The remote server's models are added to the list when it answers. Sticker Chat never starts it.
