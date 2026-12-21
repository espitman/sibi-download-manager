const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const crypto=require('node:crypto').webcrypto;

function fixture(){
  const connection={address:'http://192.168.10.2:8080',session:'scoped'};
  const data={connection},events={},requests=[];
  const event=name=>({addListener:fn=>events[name]=fn});
  const chrome={
    runtime:{onInstalled:event('install')},
    contextMenus:{removeAll:fn=>fn(),create:menu=>events.menu=menu,onClicked:event('click')},
    storage:{local:{get:async()=>data,set:async values=>Object.assign(data,values),remove:async k=>delete data[k]}},
    action:{setBadgeBackgroundColor(){},setBadgeText(){},setTitle(){}}
  };
  const ctx=vm.createContext({chrome,crypto,AbortSignal,fetch:async(url,options)=>{
    requests.push({url,options});
    return {ok:true,json:async()=>({id:'phone-id'})};
  }});
  vm.runInContext(fs.readFileSync('companion/shared/worker.js','utf8'),ctx);
  events.install();
  return {ctx,events,requests,data};
}
test('only an explicit menu action forwards the selected link and shows the phone ID',async()=>{
  const {events,requests,data}=fixture();
  assert.deepEqual([...events.menu.contexts],['link','selection']);
  await events.click({menuItemId:'other',linkUrl:'https://example.org/'});
  assert.equal(requests.length,0);
  await events.click({menuItemId:'send',linkUrl:'https://example.org/map',pageUrl:'https://private.example/'});
  assert.equal(requests.length,1);
  const {url,options}=requests[0];
  assert.equal(url,'http://192.168.10.2:8080/api/companion/send');
  assert.equal(options.credentials,'omit');
  assert.equal(options.redirect,'error');
  assert.deepEqual(JSON.parse(options.body),{url:'https://example.org/map'});
  assert.match(data.message,/phone-id/);
});
test('revocation and network failure do not report success or resend',async()=>{
  const {ctx,events,data}=fixture();
  let calls=0;
  ctx.fetch=async()=>{calls++;throw Error('offline')};
  const link={menuItemId:'send',linkUrl:'https://example.org/test'};
  await events.click(link);
  assert.match(data.message,/No confirmation/);
  ctx.fetch=async()=>{calls++;return {status:401}};
  await events.click(link);
  assert.equal(data.connection,undefined);
  await events.click(link);
  assert.equal(calls,2);
});
test('Chrome defers host permissions and has no general tab, history, cookie or download access',()=>{
  for(const name of ['chromium']){
    const m=JSON.parse(fs.readFileSync('companion/'+name+'/manifest.json'));
    assert.deepEqual(m.permissions,['contextMenus','storage','activeTab','scripting']);
    assert.equal(m.host_permissions,undefined);
    assert.deepEqual(m.optional_host_permissions,['http://*/*']);
  }
});
test('extension listing and toolbar icons resolve to square PNGs of the declared sizes',()=>{
  for(const name of ['chromium']){
    const m=JSON.parse(fs.readFileSync('companion/'+name+'/manifest.json'));
    for(const icons of [m.icons,m.action.default_icon]){
      for(const size of [16,32,48,64,128]){
        const bytes=fs.readFileSync('companion/shared/'+icons[size]);
        assert.equal(bytes.toString('ascii',1,4),'PNG');
        assert.equal(bytes.readUInt32BE(16),size);
        assert.equal(bytes.readUInt32BE(20),size);
      }
    }
  }
});

function discovery({tab,embedded,lastAddress,respond}) {
  const elements={},calls=[];
  const element=id=>elements[id]??={hidden:false,value:'',focus(){},querySelector:()=>element('connect')};
  const chrome={runtime:{getURL:file=>file},tabs:{query:async()=>[tab]},storage:{
    local:{get:async()=>({lastAddress})},onChanged:{addListener(){}}}};
  const ctx=vm.createContext({chrome,document:{getElementById:element},URL,AbortSignal,fetch:async(url,options)=>{
    if(url==='phone.json') return {json:async()=>({address:embedded})};
    assert.equal(options.credentials,'omit');
    assert.equal(options.redirect,'error');
    calls.push(url);
    return {ok:true,json:async()=>respond(url)};
  }});
  const done=vm.runInContext(fs.readFileSync('companion/shared/popup.js','utf8'),ctx);
  return {elements,calls,done};
}
test('active SDM panel wins over obsolete addresses and no other tab is queried',async()=>{
  const {elements,calls,done}=discovery({tab:{title:'SDM · Web panel',url:'http://10.22.10.45:8081/'},
    embedded:'http://192.168.1.10:8080',lastAddress:'http://192.168.1.20:8080',
    respond:()=>({service:'SDM Companion',device:'My phone'})});
  await done;
  assert.deepEqual(calls,['http://10.22.10.45:8081/api/companion/info']);
  assert.equal(elements.address.value,'http://10.22.10.45:8081');
  assert.equal(elements.discovery.textContent,'My phone');
  assert.equal(elements.manual.hidden,true);
});
test('embedded address works from an unrelated tab without sending its URL',async()=>{
  const {done,calls,elements}=discovery({tab:{title:'Private',url:'http://192.168.1.1/'},embedded:'http://172.18.1.5:9999',
    respond:()=>({service:'SDM Companion',device:'Test'})});
  await done;
  assert.deepEqual(calls,['http://172.18.1.5:9999/api/companion/info']);
  assert.equal(elements.connect.disabled,false);
});
test('bad configuration, unavailable service and wrong device offer manual entry',async()=>{
  for(const embedded of ['http://example.org','https://10.0.0.1','http://192.168.1.2:8080']){
    const {done,calls,elements}=discovery({embedded,respond:()=>({device:'Not SDM'})});
    await done;
    assert.equal(elements.manual.hidden,false);
    assert.equal(calls.length,embedded.includes('192.168')?1:0);
  }
});
test('late discovery never overwrites a manual address',async()=>{
  let finish;
  const {done,elements}=discovery({embedded:'http://10.0.0.2',respond:()=>new Promise(r=>finish=r)});
  await new Promise(r=>setImmediate(r));
  elements.toggle.onclick();
  elements.address.value='http://10.0.0.8';
  finish({service:'SDM Companion',device:'Old'});
  await done;
  assert.equal(elements.address.value,'http://10.0.0.8');
});

test('one click sends one array from the selected frame, without page or tab data',async()=>{
  const {ctx,events,requests}=fixture();
  ctx.chrome.scripting={executeScript:async ({target,func})=>{
    assert.equal(target.tabId,75);
    assert.deepEqual([...target.frameIds],[3]);
    assert.equal(func.name,'selectedLinks');
    return [{result:['https://example.org/a','https://example.org/b']}];
  }};
  await events.click({menuItemId:'send',selectionText:'Episode 1 Episode 2',frameId:3,
    pageUrl:'https://private.example',linkUrl:'https://example.org/other'}, {id:75});
  assert.equal(requests.length,1);
  assert.deepEqual(JSON.parse(requests[0].options.body),{links:['https://example.org/a','https://example.org/b']});
});
test('restricted pages forward only selected URLs and never resend a partial batch',async()=>{
  const {ctx,events,data}=fixture();
  const calls=[];
  ctx.fetch=async(_,options)=>{
    calls.push(JSON.parse(options.body));
    return {ok:true,json:async()=>({added:1,skipped:1,message:'One accepted'})};
  };
  await events.click({menuItemId:'send',selectionText:'private text file:///tmp/a'});
  assert.equal(calls.length,0);
  await events.click({menuItemId:'send',selectionText:'A https://test.example/a\nB http://test.example/b'});
  assert.deepEqual(calls,[{links:['https://test.example/a','http://test.example/b']}]);
  assert.equal(data.message,'One accepted');
});
