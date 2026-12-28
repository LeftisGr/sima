"""
Creates the key that signs SIMA releases, once. Without the same key a phone refuses an update.
Prints nothing secret. Refuses to run if a key exists.
"""
import os, secrets, subprocess, sys
folder = os.path.expanduser("~/dev/keys")
store = os.path.join(folder, "sima-release.jks")
props = os.path.join(folder, "sima-release.properties")
if os.path.exists(store) or os.path.exists(props):
    sys.exit("A key already exists. Nothing changed.")
password = secrets.token_urlsafe(24).replace("-", "x").replace("_", "y")
keytool = os.path.expanduser("~/dev/jdk/bin/keytool.exe")
env = dict(os.environ, SIMA_PW=password)
subprocess.run([keytool, "-genkeypair", "-keystore", store, "-storetype", "PKCS12", "-alias", "sima", "-keyalg", "RSA",
                "-keysize", "4096", "-validity", "18250", "-dname", "CN=SIMA, O=Blacktree", "-storepass:env", "SIMA_PW",
                "-keypass:env", "SIMA_PW"], env=env, check=True, capture_output=True)
with open(props, "w", encoding="ascii") as f:
    f.write(f"storeFile={store.replace(os.sep, '/')}\nstorePassword={password}\nkeyAlias=sima\nkeyPassword={password}\n")
print("Created", os.path.getsize(store), "bytes")
