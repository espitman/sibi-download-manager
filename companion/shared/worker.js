const ext = chrome;
ext.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.removeAll(() => chrome.contextMenus.create({
    id: 'send', title: 'Download with SDM', contexts: ['link', 'selection']
  }));
});

async function report(message, text, color) {
  await ext.storage.local.set({message});
  await ext.action.setBadgeBackgroundColor({color});
  await ext.action.setBadgeText({text});
  await ext.action.setTitle({title: message});
}

async function send(payload) {
  const {connection} = await ext.storage.local.get('connection');
  if (!connection) return report('Open SDM Companion to connect your phone.', '!', '#985322');
  await report(payload.links ? 'Sending links to phone…' : 'Sending link to phone…', '…', '#77621a');
  try {
    const response = await fetch(connection.address + '/api/companion/send', {
      method: 'POST', credentials: 'omit', redirect: 'error',
      headers: {'Content-Type':'application/json', Authorization:'Bearer ' + connection.session,
        'Idempotency-Key': crypto.randomUUID()},
      body: JSON.stringify(payload), signal: AbortSignal.timeout(60000)
    });
    if (response.status === 401) {
      await ext.storage.local.remove('connection');
      return report('Access expired or revoked. Connect again.', '!', '#985322');
    }
    const result = await response.json();
    if (response.ok && payload.links && result.message) {
      return result.skipped ? report(result.message, '!', '#985322') : report(result.message, '✓', '#277246');
    }
    if (!response.ok || !result.id) return report(result.error || 'Phone rejected the link.', '!', '#985322');
    return report('Added on phone · ' + result.id, '✓', '#277246');
  } catch {
    return report('No confirmation. Check SDM on your phone before sending again.', '!', '#985322');
  }
}
// Runs only for an explicit context-menu selection, in the frame that received the click.
// No page content other than selected HTTP(S) addresses leaves this function.
function selectedLinks(plainText) {
  const links = [];
  const appendText = text => {
    for (const match of text.matchAll(/https?:\/\/[^\s<>"`]+/gi)) links.push(match[0]);
  };
  if (typeof document === 'undefined' || document.activeElement?.matches('textarea,input')) {
    appendText(plainText);
    return links;
  }
  const selection = document.getSelection();
  if (!selection || selection.isCollapsed) {
    appendText(plainText);
    return links;
  }
  const seenAnchors = new Set();
  for (let i=0; i<selection.rangeCount; i++) {
    const range = selection.getRangeAt(i);
    const root = range.commonAncestorContainer;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, {
      acceptNode: node => range.intersectsNode(node) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT
    });
    let node = root.nodeType === Node.TEXT_NODE ? root : walker.nextNode();
    for (;node;node=walker.nextNode()) {
      const parent = node.parentElement;
      if (!parent || !parent.getClientRects().length || getComputedStyle(parent).visibility !== 'visible') continue;
      const text = node.data.slice(node === range.startContainer ? range.startOffset : 0,
        node === range.endContainer ? range.endOffset : undefined);
      if (!text.trim()) continue;
      const anchor = parent.closest('a[href]');
      if (!anchor) appendText(text);
      else if (!seenAnchors.has(anchor) && /^https?:$/i.test(anchor.protocol)) {
        seenAnchors.add(anchor);
        links.push(anchor.href);
      }
    }
  }
  return links;
}

async function sendSelection(info, tab) {
  let links;
  try {
    const [frame] = await ext.scripting.executeScript({
      target:{tabId:tab.id,frameIds:[info.frameId ?? 0]},
      func:selectedLinks, args:[info.selectionText]
    });
    links = frame.result;
  } catch {
    // Chrome restricts script access on some pages. Only use the selected text there.
    links = selectedLinks(info.selectionText);
  }
  if (!links?.length) return report('Select links or HTTP addresses first.', '!', '#985322');
  return send({links});
}

ext.contextMenus.onClicked.addListener((info, tab) => {
  if (info.menuItemId !== 'send') return;
  if (info.selectionText?.trim()) return sendSelection(info, tab);
  if (/^https?:\/\//i.test(info.linkUrl)) return send({url:info.linkUrl});
});
