"""
ChestBot Launcher: ставит Fabric 1.21.4 + Fabric API, кладёт встроенный мод chestbot.jar,
создаёт профиль в официальном лаунчере Minecraft и открывает его.
Вход в аккаунт делает официальный лаунчер (лицензионный аккаунт Microsoft).
"""
import json, os, shutil, subprocess, sys, threading, time, urllib.parse, urllib.request
import tkinter as tk
from tkinter import ttk, messagebox
import minecraft_launcher_lib as mll

MC_VERSION = "1.21.4"
PROFILE_ID = "chestbot"
GAME_DIR = mll.utils.get_minecraft_directory()                 # обычная .minecraft: мод будет работать в любом запуске Fabric 1.21.4
MC_DIR = mll.utils.get_minecraft_directory()                   # обычная .minecraft


def resource_path(name):
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, name)


def http_get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "chestbot-launcher/1.0"})
    return urllib.request.urlopen(req, timeout=60)


def download_fabric_api(mods_dir, log):
    q = urllib.parse.urlencode({"game_versions": json.dumps([MC_VERSION]), "loaders": json.dumps(["fabric"])})
    versions = json.load(http_get(f"https://api.modrinth.com/v2/project/fabric-api/version?{q}"))
    if not versions:
        raise RuntimeError("Fabric API для 1.21.4 не найден на Modrinth")
    f = next((x for x in versions[0]["files"] if x.get("primary")), versions[0]["files"][0])
    for old in os.listdir(mods_dir):
        if old.lower().startswith("fabric-api") and old.endswith(".jar"):
            os.remove(os.path.join(mods_dir, old))
    log(f"Скачиваю {f['filename']}...")
    with http_get(f["url"]) as r, open(os.path.join(mods_dir, f["filename"]), "wb") as out:
        shutil.copyfileobj(r, out)


def find_fabric_id():
    for v in mll.utils.get_installed_versions(MC_DIR):
        if v["id"].startswith("fabric-loader-") and v["id"].endswith("-" + MC_VERSION):
            return v["id"]
    return None


def write_profile(version_id):
    path = os.path.join(MC_DIR, "launcher_profiles.json")
    data = {"profiles": {}, "version": 3}
    if os.path.exists(path):
        shutil.copyfile(path, path + ".chestbot.bak")
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
    now = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime())
    data.setdefault("profiles", {})[PROFILE_ID] = {
        "name": f"ChestBot {MC_VERSION}", "type": "custom", "created": now, "lastUsed": now,
        "icon": "Chest", "lastVersionId": version_id,
    }
    data["selectedProfile"] = PROFILE_ID
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2)


def open_official_launcher():
    try:
        if sys.platform == "win32":
            subprocess.Popen(["explorer.exe", r"shell:AppsFolder\Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft"])
            return True
    except Exception:
        pass
    return False


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("ChestBot Launcher")
        self.geometry("420x230")
        self.resizable(False, False)
        ttk.Label(self, text=f"Minecraft {MC_VERSION} + Fabric + ChestBot", font=("Segoe UI", 12, "bold")).pack(pady=(16, 4))
        ttk.Label(self, text="Закрой официальный лаунчер перед установкой.").pack()
        self.status = tk.StringVar(value="Готов")
        ttk.Label(self, textvariable=self.status, wraplength=380).pack(pady=8)
        self.bar = ttk.Progressbar(self, length=360, mode="determinate")
        self.bar.pack()
        self.btn = ttk.Button(self, text="Установить и открыть", command=self.go)
        self.btn.pack(pady=14)
        ttk.Label(self, text="В игре: клавиша G — старт/стоп бота, Right Shift — настройки.", foreground="gray").pack()

    def log(self, s): self.after(0, lambda: self.status.set(s))

    def go(self):
        self.btn.config(state="disabled")
        threading.Thread(target=self.work, daemon=True).start()

    def work(self):
        try:
            mods = os.path.join(GAME_DIR, "mods")
            os.makedirs(mods, exist_ok=True)

            cb = {
                "setStatus": lambda s: self.log(s),
                "setMax": lambda m: self.after(0, lambda: self.bar.config(maximum=max(m, 1))),
                "setProgress": lambda v: self.after(0, lambda: self.bar.config(value=v)),
            }
            self.log("Ставлю Fabric (первый раз долго)...")
            mll.fabric.install_fabric(MC_VERSION, MC_DIR, callback=cb)

            vid = find_fabric_id()
            if not vid:
                raise RuntimeError("Не нашёл установленный Fabric")

            self.log("Fabric API...")
            download_fabric_api(mods, self.log)

            self.log("Копирую мод ChestBot...")
            shutil.copyfile(resource_path("chestbot.jar"), os.path.join(mods, "chestbot.jar"))

            self.log("Создаю профиль...")
            write_profile(vid)

            ok = open_official_launcher()
            self.log("Готово! В официальном лаунчере нажми Play (профиль ChestBot 1.21.4 уже выбран)."
                     if ok else "Готово! Открой официальный лаунчер и выбери профиль «ChestBot 1.21.4».")
        except Exception as e:
            self.after(0, lambda: messagebox.showerror("Ошибка", str(e)))
            self.log("Ошибка: " + str(e))
        finally:
            self.after(0, lambda: self.btn.config(state="normal"))


if __name__ == "__main__":
    App().mainloop()
