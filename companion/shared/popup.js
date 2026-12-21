const ext = globalThis.browser || chrome;
const $ = id => document.getElementById(id);
function lanAddress(raw) {
  const value = raw.trim();
  const url = new URL(value.includes('://') ? value : 'http://' + value);
  const [a,b] = url.hostname.split('.').map(Number);
  if (url.protocol !== 'http:' || url.username || url.password || url.pathname !== '/' ||
      url.search || url.hash || !/^\d+\.\d+\.\d+\.\d+$/.test(url.hostname) ||
      !(a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168))) {
    throw new Error('Enter the local IPv4 address shown on your phone.');
  }
  return url.origin;
}
const permission = address => ({origins:['http://' + new URL(address).hostname + '/*']});
let searchId = 0;
async function phoneAt(address) {
  const response = await fetch(address + '/api/companion/info', {
    credentials:'omit', redirect:'error', cache:'no-store', signal:AbortSignal.timeout(2500)
  });
  if (!response.ok) throw new Error('Phone unavailable');
  const info = await response.json();
  if (info.service !== 'SDM Companion' || typeof info.device !== 'string' || !info.device.trim()) {
    throw new Error('Not an SDM phone');
  }
  return info.device;
}

async function candidates() {
  const addresses = new Set();
  try {
    const [tab] = await ext.tabs.query({active:true, currentWindow:true});
    if (tab?.title === 'SDM · Web panel') addresses.add(lanAddress(tab.url));
  } catch { /* No activeTab grant when opened outside a web page. */ }
  const {lastAddress} = await ext.storage.local.get('lastAddress');
  if (lastAddress) {
    try { addresses.add(lanAddress(lastAddress)); } catch { /* Ignore obsolete settings. */ }
  }
  try {
    const config = await (await fetch(ext.runtime.getURL('phone.json'))).json();
    addresses.add(lanAddress(config.address));
  } catch { /* Generic builds can still use the panel tab or manual entry. */ }
  return addresses;
}

function manual(message) {
  ++searchId;
  $('discovery').className = '';
  $('discovery').textContent = message;
  $('manual').hidden = false;
  $('address').value = '';
  $('hint').textContent = 'Open SDM Companion from the web panel tab or enter the LAN address from Settings → Web panel. Use a trusted network.';
  $('connect').disabled = false;
  $('toggle').textContent = 'Search again';
  $('address').focus();
}
async function discover() {
  const id = ++searchId;
  $('manual').hidden = true;
  $('connect').disabled = true;
  $('toggle').textContent = 'Enter address manually';
  $('discovery').className = '';
  $('discovery').textContent = 'Searching for SDM…';
  $('hint').textContent = 'Keep the web panel enabled on your phone.';
  for (const address of await candidates()) {
    if (id !== searchId) return;
    try {
      const device = await phoneAt(address);
      if (id !== searchId) return;
      $('address').value = address;
      $('discovery').className = 'found';
      $('discovery').textContent = device;
      $('hint').textContent = 'Approve on your phone. Links travel over local HTTP. Use a trusted network.';
      $('connect').disabled = false;
      return;
    } catch { /* Try the next known address only. */ }
  }
  if (id === searchId) manual('Phone not found');
}
$('toggle').onclick = () => {
  $('status').textContent = '';
  if ($('manual').hidden) manual(''); else discover();
};

async function post(address, path, body, session) {
  const headers = {'Content-Type':'application/json'};
  if (session) headers.Authorization = 'Bearer ' + session;
  const response = await fetch(address + '/api/companion/' + path, {
    method:'POST', headers, body:JSON.stringify(body), credentials:'omit', redirect:'error',
    signal:AbortSignal.timeout(7000)
  });
  const result = await response.json();
  if (!response.ok) throw new Error(result.error || 'Phone declined the request.');
  return result;
}
async function render() {
  const {connection, message} = await ext.storage.local.get(['connection','message']);
  $('pair').hidden = !!connection;
  $('paired').hidden = !connection;
  $('phone').textContent = connection?.device || connection?.address || '';
  $('status').textContent = message || '';
}
async function reset(message) {
  await ext.storage.local.set({message});
  await ext.action.setBadgeText({text:''});
  await ext.action.setTitle({title:'SDM Companion'});
  await render();
}
$('pair').onsubmit = async event => {
  event.preventDefault();
  const button = $('pair').querySelector('button');
  button.disabled = true;
  $('toggle').disabled = true;
  $('address').readOnly = true;
  let address;
  try {
    address = lanAddress($('address').value);
    if (!await ext.permissions.request(permission(address))) throw new Error('Allow access to this phone to connect.');
    $('status').textContent = 'Requesting access…';
    const device = await phoneAt(address);
    const {id,ticket} = await post(address,'request',{});
    if (!id || !ticket) throw new Error('Update SDM on your phone.');
    $('status').textContent = 'Keep this popup open and tap Allow in SDM on your phone.';
    for (let i=0; i<120; i++) {
      await new Promise(resolve => setTimeout(resolve,1000));
      const reply = await post(address,'approval',{id,ticket});
      if (reply.pending) continue;
      if (!reply.session) throw new Error('No approval received.');
      await ext.storage.local.set({lastAddress:address,connection:{address,device,session:reply.session}});
      await reset('Connected · Send links only');
      return;
    }
    throw new Error('Approval timed out. Connect again.');
  } catch (error) {
    $('status').textContent = error.message || 'Check the phone address and network.';
    if (address) await ext.permissions.remove(permission(address));
  } finally { button.disabled = false; $('toggle').disabled = false; $('address').readOnly = false; }
};
$('disconnect').onclick = async () => {
  const {connection} = await ext.storage.local.get('connection');
  if (!connection) return render();
  $('disconnect').disabled = true;
  let message = 'Disconnected';
  try { await post(connection.address,'disconnect',{},connection.session); }
  catch { message = 'Disconnected locally. Revoke SDM Companion on your phone.'; }
  await ext.storage.local.remove('connection');
  await ext.permissions.remove(permission(connection.address));
  $('disconnect').disabled = false;
  await reset(message);
};
ext.storage.onChanged.addListener(changes => {
  if (changes.connection && !changes.connection.newValue) discover();
  if (changes.message || changes.connection) render();
});
async function initialize() {
  await render();
  if (!$('pair').hidden) return discover();
  const {connection} = await ext.storage.local.get('connection');
  if (!connection) return;
  const [preferred] = await candidates();
  if (preferred && preferred !== connection.address) {
    try {
      const device = await phoneAt(preferred);
      if (!$('paired').hidden) {
        $('status').textContent = 'New panel found · ' + device + '. Disconnect, then approve the new address on your phone.';
      }
    } catch { /* Leave the existing grant unchanged. */ }
  }
}
initialize();
