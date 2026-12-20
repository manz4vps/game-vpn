#!/usr/bin/env python3
"""Baca tabel JNINativeMethod dari hev-jni.c dan generate kelas Java hev.htproxy.TProxyService yang PERSIS cocok."""
import glob, os, re, sys

src_root, out = sys.argv[1], sys.argv[2]
cands = glob.glob(os.path.join(src_root, "**", "hev-jni.c"), recursive=True)
if not cands:
    print("hev-jni.c tidak ditemukan -> pakai kelas bawaan"); sys.exit(0)
path = cands[0]
text = open(path, encoding="utf-8", errors="ignore").read()
print("== file:", path)
print("== FindClass / PKGNAME / CLSNAME di sumber ==")
for m in re.finditer(r"[^\n]*(FindClass|PKGNAME|CLSNAME|RegisterNatives)[^\n]*", text):
    print(m.group(0).strip())

entries = re.findall(r'\{\s*"([A-Za-z0-9_]+)"\s*,\s*"([^"]+)"\s*,', text)
print("== native methods yang didaftarkan ==")
for n, s in entries:
    print(" ", n, s)
if not entries:
    print("tabel native tidak terbaca -> pakai kelas bawaan"); sys.exit(0)

PRIM = {"Z": "boolean", "B": "byte", "C": "char", "S": "short", "I": "int",
        "J": "long", "F": "float", "D": "double", "V": "void"}

def parse_type(sig, i):
    arr = 0
    while sig[i] == "[":
        arr += 1; i += 1
    if sig[i] == "L":
        j = sig.index(";", i); t = sig[i + 1:j].replace("/", "."); i = j + 1
    else:
        t = PRIM[sig[i]]; i += 1
    return t + "[]" * arr, i

def parse_sig(sig):
    i, params = 1, []
    while sig[i] != ")":
        t, i = parse_type(sig, i); params.append(t)
    ret, _ = parse_type(sig, i + 1)
    return params, ret

lines = ["package hev.htproxy;", "", "public class TProxyService {",
         '    static { System.loadLibrary("hev-socks5-tunnel"); }']
for name, sig in entries:
    params, ret = parse_sig(sig)
    args = ", ".join(f"{t} p{k}" for k, t in enumerate(params))
    lines.append(f"    public static native {ret} {name}({args});")
lines.append("}")
os.makedirs(os.path.dirname(out), exist_ok=True)
open(out, "w").write("\n".join(lines) + "\n")
print("== TProxyService.java hasil generate ==")
print("\n".join(lines))
