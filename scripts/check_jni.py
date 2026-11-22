#!/usr/bin/env python3
"""Confere se toda `external fun` do Kotlin tem a função JNI correspondente no Rust/C++.

Um nome errado não quebra a compilação, mas derruba o app em tempo de execução
(UnsatisfiedLinkError). Roda no CI antes do build.
"""
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parent.parent
kotlin = root / "app/src/main/java"
native_src = "".join(
    p.read_text(errors="ignore")
    for pattern in ("native/src/**/*.rs", "app/src/main/cpp/**/*.cpp")
    for p in root.glob(pattern)
)

missing = []
for kt in kotlin.rglob("*.kt"):
    text = kt.read_text()
    pkg = re.search(r"^package\s+([\w.]+)", text, re.M)
    if not pkg or "external fun" not in text:
        continue
    # classe/objeto que contém as funções externas
    owner = re.search(r"^(?:object|class)\s+(\w+)", text, re.M)
    for fn in re.findall(r"external\s+fun\s+(\w+)", text):
        symbol = "Java_" + pkg.group(1).replace("_", "_1").replace(".", "_") + "_" + owner.group(1) + "_" + fn
        if symbol not in native_src:
            missing.append(f"{kt.relative_to(root)}: {symbol}")

if missing:
    print("Funções JNI sem implementação nativa:")
    print("\n".join(missing))
    sys.exit(1)
print("JNI ok")
