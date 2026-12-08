#!/usr/bin/env python3
"""16 KB ELF page-size alignment denetimi.

`app/libs/*.aar` içindeki tüm `jni/arm64-v8a/*.so` ve `jni/x86_64/*.so`
dosyalarının ELF64 program header'larındaki `PT_LOAD` satırlarının
`p_align` değerlerini saf Python ile (`struct` + `zipfile`, harici araç
gerektirmeden) okur ve 16384 (16 KB) hizalı olup olmadığını denetler.

Android 15+ 16 KB page-size gereksinimi: tüm LOAD segmentleri 16 KB
(0x4000) hizalı yüklenmelidir. `p_align < 16384` ya da 16384'ün katı
olmayan değer FAIL sayılır.

Kullanım:
    python3 scripts/check_16kb_alignment.py [aar_libs_dir]

Varsayılan klasör: <repo>/app/libs (bu betiğin bir üst dizinine göre).
Çıkış kodu: tüm so'lar uyumluysa 0, aksi halde 1.
"""

from __future__ import annotations

import struct
import sys
import zipfile
from pathlib import Path

PT_LOAD = 1
REQUIRED_ALIGN = 16384  # 16 KB
ELF_MAGIC = b"\x7fELF"
EI_CLASS_64 = 2

# ELF64 program header (64-bit) alanları — little-endian:
#   p_type    uint32  @ 0
#   p_flags   uint32  @ 4
#   p_offset  uint64  @ 8
#   p_vaddr   uint64  @ 16
#   p_paddr   uint64  @ 24
#   p_filesz  uint64  @ 32
#   p_memsz   uint64  @ 40
#   p_align   uint64  @ 48
PHDR_FMT = "<IIQQQQQQ"
PHDR_SIZE = struct.calcsize(PHDR_FMT)  # 56


def parse_elf64_loads(data: bytes):
    """(segments, error) — segments: list[(p_type, p_align)]; error str ya da None."""
    if len(data) < 64:
        return [], "dosya çok küçük (< 64 bayt), ELF değil"
    if data[:4] != ELF_MAGIC:
        return [], "ELF magic yok (\\x7fELF)"
    ei_class = data[4]
    ei_data = data[5]  # 1 = little-endian, 2 = big-endian
    if ei_class != EI_CLASS_64:
        return [], f"ELF64 değil (EI_CLASS={ei_class}); 32-bit so 16 KB kuralına dahil değil"
    if ei_data != 1:
        return [], f"big-endian ELF (EI_DATA={ei_data}) — bu denetim little-endian bekler"

    (e_phoff,) = struct.unpack_from("<Q", data, 0x20)      # program header offset
    (e_phentsize,) = struct.unpack_from("<H", data, 0x36)  # bir program header'ın boyu
    (e_phnum,) = struct.unpack_from("<H", data, 0x38)      # program header sayısı

    if e_phnum == 0xFFFF:
        # PN_XNUM: gerçek sayı section header'ın sh_info alanında
        (e_shoff,) = struct.unpack_from("<Q", data, 0x28)
        (e_shentsize,) = struct.unpack_from("<H", data, 0x3A)
        (e_shnum,) = struct.unpack_from("<H", data, 0x3C)
        if e_shnum == 0 or e_shoff == 0 or e_shentsize == 0:
            return [], "PN_XNUM: gerçek program header sayısı çözümlenemedi"
        # section header 0'ın sh_info'su (+36) gerçek e_phnum'dur
        (e_phnum,) = struct.unpack_from("<I", data, e_shoff + 0x24)

    phdr_size = e_phentsize if e_phentsize else PHDR_SIZE
    if phdr_size < PHDR_SIZE:
        return [], f"beklenmedik e_phentsize={phdr_size} (< {PHDR_SIZE})"

    segments = []
    for i in range(e_phnum):
        off = e_phoff + i * phdr_size
        if off + PHDR_SIZE > len(data):
            return [], f"program header {i} dosya sınırını aşıyor (offset {off})"
        fields = struct.unpack_from(PHDR_FMT, data, off)
        p_type, p_align = fields[0], fields[7]
        segments.append((p_type, p_align))

    return segments, None


def check_so(data: bytes):
    segments, error = parse_elf64_loads(data)
    if error:
        return {"error": error, "loads": [], "ok": False}
    loads = [(ptype, palign) for ptype, palign in segments if ptype == PT_LOAD]
    if not loads:
        return {"error": "PT_LOAD segmenti yok", "loads": [], "ok": False}
    ok = all(a >= REQUIRED_ALIGN and a % REQUIRED_ALIGN == 0 for _, a in loads)
    return {"error": None, "loads": loads, "ok": ok}


def scan_aar(aar_path: Path):
    results = []
    try:
        with zipfile.ZipFile(aar_path) as zf:
            for name in sorted(zf.namelist()):
                if not name.endswith(".so"):
                    continue
                parts = name.split("/")
                # Beklenen: jni/<abi>/<lib>.so
                if len(parts) < 3 or parts[0] != "jni":
                    continue
                abi = parts[1]
                if abi not in ("arm64-v8a", "x86_64"):
                    continue
                try:
                    data = zf.read(name)
                except Exception as e:  # noqa: BLE001
                    results.append({
                        "aar": aar_path.name, "entry": name, "abi": abi,
                        "ok": False, "error": f"okunamadı: {e}", "loads": [],
                    })
                    continue
                r = check_so(data)
                results.append({
                    "aar": aar_path.name, "entry": name, "abi": abi,
                    "ok": r["ok"], "error": r["error"], "loads": r["loads"],
                    "size": len(data),
                })
    except zipfile.BadZipFile:
        results.append({
            "aar": aar_path.name, "entry": "(aar)", "abi": "-",
            "ok": False, "error": "bozuk ZIP/AAR dosyası", "loads": [],
        })
    return results


def main() -> int:
    script_dir = Path(__file__).resolve().parent
    default_libs = script_dir.parent / "app" / "libs"
    libs_dir = Path(sys.argv[1]) if len(sys.argv) > 1 else default_libs

    print(f"16 KB ELF page-size alignment denetimi — {libs_dir}")
    print(f"Gerekli p_align: {REQUIRED_ALIGN} bayt (0x{REQUIRED_ALIGN:x})")
    print()

    if not libs_dir.is_dir():
        print(f"HATA: klasör bulunamadı: {libs_dir}")
        return 1

    aars = sorted(libs_dir.glob("*.aar"))
    if not aars:
        print(f"UYARI: {libs_dir} altında .aar dosyası yok.")
        return 0

    all_results = []
    for aar in aars:
        all_results.extend(scan_aar(aar))

    if not all_results:
        print("jni/arm64-v8a veya jni/x86_64 altında .so bulunamadı.")
        return 0

    fail_count = 0
    current_aar = None
    for r in all_results:
        if r["aar"] != current_aar:
            current_aar = r["aar"]
            print(f"== {current_aar} ==")
        status = "PASS" if r["ok"] else "FAIL"
        if not r["ok"]:
            fail_count += 1
        size = r.get("size", 0)
        print(f"  [{status}] {r['entry']}  (abi={r['abi']}, {size} bayt)")
        if r["error"]:
            print(f"         hata: {r['error']}")
        else:
            for i, (ptype, palign) in enumerate(r["loads"]):
                marker = "ok" if (palign >= REQUIRED_ALIGN and palign % REQUIRED_ALIGN == 0) else "FAIL"
                print(f"         PT_LOAD[{i}] p_align={palign} (0x{palign:x})  -> {marker}")
    print()
    print(f"Toplam .so: {len(all_results)} | PASS: {len(all_results) - fail_count} | FAIL: {fail_count}")
    print("SONUÇ: " + ("TÜM LOAD SEGMENTLERİ 16 KB HİZALI" if fail_count == 0 else "16 KB HİZALAMA İHLALİ VAR"))
    return 0 if fail_count == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
