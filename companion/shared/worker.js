const ext = globalThis.browser || chrome;
ext.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.removeAll(() => chrome.contextMenus.create({
    id: 'send', title: 'Download with SDM', contexts: ['link'],
    targetUrlPatterns: ['http://*/*', 'https://*/*']
  }));
});

async function report(message, text, color) {
  await ext.storage.local.set({message});
  await ext.action.setBadgeBackgroundColor({color});
  await ext.action.setBadgeText({text});
  await ext.action.setTitle({title: message});
}

async function sendLink(url) {
  const {connection} = await ext.storage.local.get('connection');
  if (!connection) return report('Open SDM Companion to connect your phone.', '!', '#985322');
  await report('Sending link to phone…', '…', '#77621a');
  try {
    const response = await fetch(connection.address + '/api/companion/send', {
      method: 'POST', credentials: 'omit', redirect: 'error',
      headers: {'Content-Type':'application/json', Authorization:'Bearer ' + connection.session,
        'Idempotency-Key': crypto.randomUUID()},
      body: JSON.stringify({url}), signal: AbortSignal.timeout(60000)
    });
    if (response.status === 401) {
      await ext.storage.local.remove('connection');
      return report('Access expired or revoked. Connect again.', '!', '#985322');
    }
    const result = await response.json();
    if (!response.ok || !result.id) return report(result.error || 'Phone rejected the link.', '!', '#985322');
    return report('Added on phone · ' + result.id, '✓', '#277246');
  } catch {
    return report('No confirmation. Check SDM on your phone before sending again.', '!', '#985322');
  }
}
ext.contextMenus.onClicked.addListener(info => {
  if (info.menuItemId === 'send' && info.linkUrl) return sendLink(info.linkUrl);
});
