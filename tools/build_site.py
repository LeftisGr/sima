"""
Fills the download page with the facts of the APK it offers, so that the two cannot disagree.

    python tools/build_site.py <release.apk>

Pictures come from site/template/img (made by tools/make_images.py).

Writes site/landing, which is what gets deployed.
"""
import glob, hashlib, os, re, shutil, subprocess, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
apk = sys.argv[1]
tools = sorted(glob.glob(os.path.expanduser("~/dev-tools/android-sdk/build-tools/*")))[-1]
info = subprocess.run([os.path.join(tools, "aapt2.exe"), "dump", "badging", apk], capture_output=True, text=True, encoding="utf-8", check=True).stdout
package, code, version = re.search(r"name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info).groups()
abis = re.search(r"native-code: (.*)", info).group(1)
if package != "app.blacktree.sima" or "arm64-v8a" not in abis or "debuggable" in info:
    sys.exit(f"Not a release for phones: {package} {abis}")
java = dict(os.environ, JAVA_HOME=os.path.expanduser("~/dev/jdk"))
signer = subprocess.run([os.path.join(tools, "apksigner.bat"), "verify", "--print-certs", apk], capture_output=True, text=True, env=java, shell=True)
if signer.returncode or "CN=SIMA" not in signer.stdout:
    sys.exit("Not signed with the SIMA release key:\n" + signer.stdout + signer.stderr)

out = os.path.join(ROOT, "site", "landing")
shutil.rmtree(os.path.join(out, "sima"), ignore_errors=True)
os.makedirs(os.path.join(out, "sima"))
template = os.path.join(ROOT, "site", "template")
shutil.copy(os.path.join(template, "vercel.json"), out)
shutil.copy(os.path.join(template, "icon.svg"), os.path.join(out, "sima"))
shutil.copytree(os.path.join(template, "img"), os.path.join(out, "sima", "img"))
for legal in ("privacy.html", "terms.html"):
    shutil.copy(os.path.join(template, legal), os.path.join(out, "sima"))
shutil.copy(apk, os.path.join(out, "sima", "sima.apk"))
data = open(apk, "rb").read()
page = open(os.path.join(template, "index.html"), encoding="utf-8").read()
for key, value in {"VERSION": version, "SIZE": str(round(len(data) / 1e6)), "SHA": hashlib.sha256(data).hexdigest()}.items():
    page = page.replace(f"@{key}@", value)
open(os.path.join(out, "sima", "index.html"), "w", encoding="utf-8", newline="\n").write(page)
import json
json.dump({"versionCode": int(code), "versionName": version, "size": len(data), "sha256": hashlib.sha256(data).hexdigest()},
          open(os.path.join(out, "sima", "version.json"), "w", encoding="utf-8", newline="\n"))
print(f"{package} {version} ({code}), {abis}, {len(data) / 1e6:.1f} MB")
