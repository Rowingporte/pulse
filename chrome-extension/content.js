// Adds a ♥ button to the YouTube player bar; click = add this video to Pulse favourites (toggle).
(() => {
  const ID = "pulse-fav-btn";
  let busy = false;

  const videoId = () => new URLSearchParams(location.search).get("v");
  const text = (sel) => (document.querySelector(sel)?.textContent || "").trim();

  function currentTrack() {
    const vid = videoId();
    if (!vid || location.pathname !== "/watch") return null;
    const title = text("ytd-watch-metadata h1") || text("h1.ytd-watch-metadata") ||
      document.title.replace(/ - YouTube$/, "");
    const artist = text("ytd-watch-metadata ytd-channel-name a") || text("#owner #channel-name a");
    const video = document.querySelector("video.html5-main-video");
    return { videoId: vid, title, artist, duration: video && isFinite(video.duration) ? Math.round(video.duration) : 0 };
  }

  const send = (msg) => new Promise((res) => chrome.runtime.sendMessage(msg, (r) => res(r || { ok: false, error: "Extension indisponible" })));

  function toast(msg, ok = true) {
    let t = document.getElementById("pulse-toast");
    if (!t) { t = document.createElement("div"); t.id = "pulse-toast"; document.body.appendChild(t); }
    t.textContent = msg;
    t.className = ok ? "show" : "show err";
    clearTimeout(t._h);
    t._h = setTimeout(() => (t.className = ""), 3000);
  }

  function paint(btn, fav) {
    btn.classList.toggle("on", !!fav);
    btn.title = fav ? "Dans tes favoris Pulse (cliquer pour retirer)" : "Ajouter aux favoris Pulse";
    btn.textContent = fav ? "♥" : "♡";
  }

  async function toggle(btn) {
    const track = currentTrack();
    if (!track || busy) return;
    busy = true;
    const want = !btn?.classList.contains("on");
    const r = await send({ type: "fav", track: { ...track, favourite: want } });
    busy = false;
    if (!r.ok) return toast("Pulse : " + r.error, false);
    if (btn) paint(btn, r.favourite);
    toast(r.favourite ? "♥ Ajouté aux favoris Pulse" : "Retiré des favoris Pulse");
  }

  async function refresh() {
    const bar = document.querySelector(".ytp-right-controls");
    const vid = videoId();
    let btn = document.getElementById(ID);
    if (!bar || !vid || location.pathname !== "/watch") { btn?.remove(); return; }
    if (!btn) {
      btn = document.createElement("button");
      btn.id = ID;
      btn.className = "ytp-button";
      btn.addEventListener("click", (e) => { e.stopPropagation(); toggle(btn); });
      bar.prepend(btn);
    }
    paint(btn, false);
    const r = await send({ type: "isfav", videoId: vid });
    if (r.ok && videoId() === vid) paint(btn, r.favourite);
  }

  chrome.runtime.onMessage.addListener((msg, _s, reply) => {
    if (msg.type === "add-current") { toggle(document.getElementById(ID)); reply(true); }
  });

  document.addEventListener("yt-navigate-finish", () => setTimeout(refresh, 300));
  new MutationObserver(() => { if (!document.getElementById(ID) && document.querySelector(".ytp-right-controls") && videoId()) refresh(); })
    .observe(document.body, { childList: true, subtree: true });
  refresh();
})();
