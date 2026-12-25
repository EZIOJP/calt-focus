const button = document.querySelector("#enable");
const hint = document.querySelector("#hint");
let deadline = 0;
chrome.management.getAll().then(items=>{
  const gate=items.find(i=>i.type==="extension" && i.name==="CALT Gate (blocker)" && !i.enabled);
  if(!gate)return;
  button.disabled=false;
  button.onclick=()=>chrome.management.setEnabled(gate.id,true).catch(()=>{
    hint.textContent="Open your browser’s Extensions menu and enable CALT Gate there.";
  });
});
async function refresh(){
  deadline=await chrome.runtime.sendMessage({type:"GATE_REQUIRED_STATE"});
  if(!deadline) window.close();
}
refresh();
setInterval(()=>{
  if(!deadline)return;
  const remaining=Math.max(0,Math.ceil((deadline-Date.now())/1000));
  document.querySelector("#time").textContent=remaining+" seconds";
  if(!remaining) refresh();
},500);
