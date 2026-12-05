// All traffic to the desktop app goes through here (service worker): its Origin is chrome-extension://…,
// which is what Pulse Desktop requires; a web page can never produce it.
const BASE = "http://127.0.0.1:47831";

async function call(path, body) {
  try {
    const r = await fetch(BASE + path, body
      ? { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }
      : undefined);
    const j = await r.json();
    return r.ok ? { ok: true, ...j } : { ok: false, error: j.error || "Erreur " + r.status };
  } catch (e) {
    return { ok: false, error: "Pulse Desktop n'est pas lancé" };
  }
}

chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  if (msg.type === "fav") call("/fav", msg.track).then(reply);
  else if (msg.type === "isfav") call("/fav/" + encodeURIComponent(msg.videoId)).then(reply);
  else return false;
  return true; // async reply
});

// toolbar icon / shortcut: ask the page for the current video, then add it
async function addFromTab(tab) {
  if (!tab || !tab.id) return;
  try { await chrome.tabs.sendMessage(tab.id, { type: "add-current" }); } catch (e) { /* not a YouTube tab */ }
}
chrome.action.onClicked.addListener(addFromTab);
chrome.commands.onCommand.addListener(async (cmd) => {
  if (cmd !== "add-to-pulse") return;
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  addFromTab(tab);
});
