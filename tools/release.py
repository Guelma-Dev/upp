#!/usr/bin/env python3
"""توليد update.json من APK الموقع نفسه (docs/updates.md): لا يكتب باليد أبدا.

الاستعمال:
  python3 tools/release.py <apk> [--channel trial|stable] [--mandatory] [--notes "..."]

- يقرأ versionCode/versionName من مانيفست APK عبر aapt2.
- يحسب size وsha256 من بايتات APK، وينسخه باسم upp-<version>-<sha8>.apk في جذر المشروع.
- يكتب update-trial.json أو update.json في الجذر وفي web/.
- حارس: يرفض versionCode أصغر أو يساوي المنشور في نفس القناة.
- mandatory لا يفعل إلا بعلم صريح (أمر محمد)، وtrial إجباريه مطفي في التطبيق دائما.
ترتيب النشر: APK أولا، ثم ملف القناة أخيرا، في أقل دفعات GitHub.
"""
import argparse, hashlib, json, os, re, shutil, subprocess, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
BASE = "https://guelma-dev.github.io/upp/"


def badging(apk):
    aapt2 = os.environ.get("AAPT2", os.path.expanduser(
        "~/workspace/tools/android-sdk/build-tools/34.0.0/aapt2"))
    out = subprocess.run([aapt2, "dump", "badging", apk],
                         capture_output=True, text=True, check=True).stdout
    m = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", out)
    if not m:
        sys.exit("PREFLIGHT: cannot read APK badging")
    if m.group(1) != "dz.guelma.upp":
        sys.exit(f"PREFLIGHT: package {m.group(1)} != dz.guelma.upp")
    return int(m.group(2)), m.group(3)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("apk")
    ap.add_argument("--channel", choices=["trial", "stable"], default="trial")
    ap.add_argument("--mandatory", action="store_true")
    ap.add_argument("--notes", default="تحديث لإصلاح بعض المشاكل")
    a = ap.parse_args()

    code, name = badging(a.apk)
    data = open(a.apk, "rb").read()
    sha = hashlib.sha256(data).hexdigest()
    apk_name = f"upp-{name}-{sha[:8]}.apk"
    channel_file = "update-trial.json" if a.channel == "trial" else "update.json"

    for place in [ROOT, os.path.join(ROOT, "web")]:
        existing = os.path.join(place, channel_file)
        if os.path.exists(existing):
            try:
                old = json.load(open(existing, encoding="utf-8"))
                if int(old.get("versionCode", 0)) >= code and old.get("sha256") != sha:
                    sys.exit(f"GUARD: {channel_file} already at code "
                             f"{old.get('versionCode')} >= {code}")
            except (ValueError, TypeError):
                pass

    shutil.copyfile(a.apk, os.path.join(ROOT, apk_name))
    info = {
        "versionCode": code,
        "versionName": name,
        "apkUrl": BASE + apk_name,
        "size": len(data),
        "sha256": sha,
        "mandatory": bool(a.mandatory and a.channel == "stable"),
        "notes": a.notes,
    }
    for place in [ROOT, os.path.join(ROOT, "web")]:
        with open(os.path.join(place, channel_file), "w", encoding="utf-8") as f:
            json.dump(info, f, ensure_ascii=False, indent=2)
            f.write("\n")
    print(json.dumps(info, ensure_ascii=False))
    print(f"OK {channel_file} + {apk_name} — push APK first, channel file last")


if __name__ == "__main__":
    main()
