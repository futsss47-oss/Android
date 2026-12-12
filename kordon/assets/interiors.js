"use strict";
const LEGACY_BUILDINGS=["c:road-workshop","c:road-shop","c:forester-home","c:estate","c:vehicle-depot","c:pump","c:hospital"];
const PARTS=[
 {id:"food",name:"Еда",kg:.62,icon:"▰"}, {id:"ammo",name:"Патроны",kg:.028,icon:"▦"},
 {id:"parts",name:"Детали",kg:2.4,icon:"⚙"}, {id:"wood",name:"Доски",kg:1.75,icon:"▤"}
];
const CAPACITY_KG=26.0;
const INTERIOR_CACHE=new Map();
const boundsMeet=(x,y,r,[a,b,w,h])=>x+r>a&&x-r<a+w&&y+r>b&&y-r<b+h;
function mass(state=s){return PARTS.reduce((a,b)=>a+(Number(state[b.id])||0)*b.kg,0)}
function kg(n){return n.toLocaleString("ru-RU",{minimumFractionDigits:1,maximumFractionDigits:1})+" кг"}
function stableBuilding(i){return LEGACY_BUILDINGS[i]||buildings[i]?.stableId;}
function interiorType(b){return /garage|depot|pump|mill|quarry|post/.test(b.kind)?"work":/shop|clinic|town/.test(b.kind)?"shop":"home"}
const insideTemplates={
 home:{
  floors:["boards","tiles"],axis:"v",join:.51,door:.47,
  furn:[
   [.11,.13,.31,.16,"bed"],[.11,.36,.15,.23,"dresser","wardrobe","Шкаф"],
   [.70,.14,.12,.19,"fridge","fridge","Холодильник"],[.83,.14,.09,.22,"counter"],
   [.69,.51,.22,.13,"table"],[.74,.72,.10,.08,"chair"]
  ]
 },
 shop:{
  floors:["tiles","stock"],axis:"h",join:.42,door:.55,
  furn:[
   [.13,.12,.19,.16,"shelves","stock","Складской стеллаж"],[.72,.13,.16,.13,"crates"],
   [.13,.58,.22,.12,"counter"],[.12,.8,.19,.095,"crate","cashbox","Ящик у кассы"],
   [.70,.63,.17,.12,"cooler","cooler","Витрина-холодильник"],[.89,.52,.06,.24,"shelves"]
  ]
 },
 work:{
  floors:["concrete","stock"],axis:"v",join:.58,door:.46,
  furn:[
   [.11,.12,.32,.15,"bench","bench","Ящик верстака"],[.13,.37,.14,.12,"tyres"],
   [.12,.66,.2,.11,"crate","spares","Ящик запчастей"],[.77,.16,.14,.21,"cabinet","cabinet","Шкаф инструментов"],
   [.77,.63,.15,.13,"machine"]
  ]
 }
};
function interior(i){
 if(INTERIOR_CACHE.has(i))return INTERIOR_CACHE.get(i);
 const b=buildings[i],id=stableBuilding(i),type=interiorType(b),src=insideTemplates[type],x=b.x,y=b.y,w=b.w,h=b.h;
 const floor=[x+5,y+5,w-10,h-10],wall=4.2;
 const gap=29,vert=src.axis==="v",dx=x+w*(vert?src.join:src.door),dy=y+h*(vert?src.door:src.join);
 const seam=vert?[dx-wall/2,y+5,wall,h-10]:[x+5,dy-wall/2,w-10,wall];
 const door=vert?[dx-wall/2,dy-gap/2,wall,gap]:[dx-gap/2,dy-wall/2,gap,wall];
 const walls=vert?[[seam[0],seam[1],wall,dy-gap/2-seam[1]],[seam[0],dy+gap/2,wall,y+h-5-(dy+gap/2)]]:[[seam[0],seam[1],dx-gap/2-seam[0],wall],[dx+gap/2,seam[1],x+w-5-(dx+gap/2),wall]];
 const fixtures=src.furn.map(([l,t,m,d,kind,slot,label])=>{
  const box=[x+w*l,y+h*t,w*m,h*d],face=(l<.50?1:-1);
  // Interaction is from the aisle side, not through the blocked furniture.
  return {box,kind,slot,label,point:{x:box[0]+(face>0?box[2]+10:-10),y:box[1]+box[3]*.56}};
 });
 const itemSets={};
 const containers=fixtures.filter(f=>f.slot);
 if(id==="c:road-workshop") {
  itemSets.bench=[b.loot[0],b.loot[1],Math.min(1,b.loot[2]),0];
  itemSets.spares=[0,0,Math.max(0,b.loot[2]-1),b.loot[3]];
  itemSets.cabinet=[0,0,0,0];
 }else{
  containers.forEach((f,j)=>itemSets[f.slot]=b.loot.map((n,k)=>{
   const focus=type==="home"?[1,0,0,0][k]:type==="shop"?[2,0,1,1][k]:[0,0,1,1][k];
   return j===Math.min(containers.length-1,focus)?n:0;
  }));
 }
 const exit=roomExit(i),value={i,b,id,type,src,vert,dx,dy,floor,wall,door,walls,fixtures,containers,itemSets,exit};
 INTERIOR_CACHE.set(i,value);return value;
}
function edits(room,state=s){return state.structures[room.id]||null;}
function doorOpen(room,state=s){return edits(room,state)?.doorOpen===true}
function insideWalls(room,state=s){return doorOpen(room,state)?room.walls:[...room.walls,room.door]}
function stock(room,slot,state=s){
 const row=edits(room,state);
 if(row&&row.slots&&Object.prototype.hasOwnProperty.call(row.slots,slot))return row.slots[slot];
 // Legacy saves mark the single old shelf as emptied; honor all such flags.
 if(state.depleted.includes(room.id))return [0,0,0,0];
 return room.itemSets[slot]||[0,0,0,0];
}
function insideBlocked(room,x,y,r,state=s){
 const [a,b,w,h]=room.floor;
 return x-r<a||y-r<b||x+r>a+w||y+r>b+h||insideWalls(room,state).some(v=>boundsMeet(x,y,r,v))||room.fixtures.some(v=>boundsMeet(x,y,r,v.box));
}
function moveInside(room,p,dx,dy,r=5){
 if(!insideBlocked(room,p.x+dx,p.y,r))p.x+=dx;
 if(!insideBlocked(room,p.x,p.y+dy,r))p.y+=dy;
}
function clipSegment(box,x,y,dx,dy){
 const [a,b,w,h]=box;
 let lo=0,hi=1;
 for(const [p,d,l,r] of [[x,dx,a,a+w],[y,dy,b,b+h]]){
  if(Math.abs(d)<1e-8){if(p<l||p>r)return 2;continue;}
  let m=(l-p)/d,n=(r-p)/d;if(m>n)[m,n]=[n,m];
  lo=Math.max(lo,m);hi=Math.min(hi,n);if(lo>hi)return 2;
 }
 return lo;
}
function insideSight(room,a,b,state=s){return !insideWalls(room,state).some(r=>clipSegment(r,a.x,a.y,b.x-a.x,b.y-a.y)<.999)}
function insideVisible(room,actor){
 const {floor}=room,[x,y,w,h]=floor,blocks=insideWalls(room);
 const angles=[];
 const corners=[[x,y],[x+w,y],[x+w,y+h],[x,y+h],...blocks.flatMap(([l,t,m,n])=>[[l,t],[l+m,t],[l+m,t+n],[l,t+n]])];
 for(const [a,b] of corners){const theta=Math.atan2(b-actor.y,a-actor.x);angles.push(theta-.0011,theta,theta+.0011);}
 angles.sort((a,b)=>a-b);
 return angles.map(a=>{
  const dx=Math.cos(a)*400,dy=Math.sin(a)*400,px=actor.x,py=actor.y;
  let f=1;
  if(dx>0)f=Math.min(f,(x+w-px)/dx);else if(dx<0)f=Math.min(f,(x-px)/dx);
  if(dy>0)f=Math.min(f,(y+h-py)/dy);else if(dy<0)f=Math.min(f,(y-py)/dy);
  for(const r of blocks)f=Math.min(f,clipSegment(r,px,py,dx,dy));
  return [px+Math.max(0,f)*dx,py+Math.max(0,f)*dy];
 });
}
function setRoomEdit(state,room,change){
 const v=state.structures[room.id]||{doorOpen:false,slots:{}};
 state.structures={...state.structures,[room.id]:{...v,...change}};
}
function toggleRoomDoor(room){
 const old=doorOpen(room);if(old&&[s.p,s.companion].some(q=>q&&boundsMeet(q.x,q.y,5.4,room.door)))return say("Освободи дверной проём");
 const next={...s};setRoomEdit(next,room,{doorOpen:!old});
 if(commitWorld(next)){say(!old?"Дверь открыта":"Дверь закрыта");redrawStorage();}
}
let activeStorage=null,transferAmount=1;
function beginStorage(room,slot){
 const target=room.containers.find(row=>row.slot===slot);
 if(!target||s.hidden!==room.i||dist(s.p,target.point)>34||!insideSight(room,s.p,target.point))return say("Подойди к предмету с другой стороны");
 activeStorage={room,slot};transferAmount=1;resetInput();$("storePanel").hidden=false;redrawStorage();$("storeClose").focus();
}
function dismissStorage(){
 if(!activeStorage)return false;
 activeStorage=null;$("storePanel").hidden=true;resetInput();return true;
}
function roomTransfer(index,direction,num){
 if(!activeStorage)return false;
 const {room,slot}=activeStorage,container=room.containers.find(c=>c.slot===slot);
 if(s.hidden!==room.i||!container||dist(s.p,container.point)>34||!insideSight(room,s.p,container.point))return false;
 if(!Number.isInteger(index)||index<0||index>=PARTS.length||(direction!==1&&direction!==-1))return false;
 const item=PARTS[index],cur=stock(room,slot),available=direction===1?cur[index]:s[item.id];
 const qty=num==="all"?available:Number(num);
 if(!Number.isSafeInteger(qty)||qty<1||qty>available){storageFeedback("Столько предметов нет.");return false;}
 if(direction===1&&mass()+item.kg*qty>CAPACITY_KG+1e-6){storageFeedback("Перегруз. Выбери меньше или положи часть вещей обратно.");return false;}
 const next={...s,[item.id]:s[item.id]+qty*direction},stockNew=cur.slice();
 stockNew[index]-=qty*direction;
 const row=edits(room);
 setRoomEdit(next,room,{slots:{...(row?.slots||{}),[slot]:stockNew}});
 if(direction===1&&!next.looted.includes(room.i))next.looted=[...next.looted,room.i];
 if(direction===1&&(s.looted.indexOf(room.i)<0)){next.xp=s.xp.slice();next.xp[0]++;}
 if(!commitWorld(next)){storageFeedback("Сохранить перенос не удалось. Вещи остались на местах.");return false;}
 redrawStorage();storageFeedback(direction===1?"Взято: "+qty:"Положено: "+qty);hud();return true;
}
function storageFeedback(s){$("storeMessage").textContent=s;}
function redrawStorage(){
 if(!activeStorage)return;
 const {room,slot}=activeStorage,row=room.containers.find(c=>c.slot===slot),q=stock(room,slot);
 $("storeName").textContent=row.label;$("storeLocation").textContent=room.b.name;
 $("storeMass").textContent=kg(mass())+" / "+kg(CAPACITY_KG);
 $("storeWeight").value=mass();$("storeQty").textContent=transferAmount==="all"?"Всё":String(transferAmount);
 $("storeAll").setAttribute("aria-pressed",String(transferAmount==="all"));
 const entries=$("storeRows");entries.textContent="";
 PARTS.forEach((p,i)=>{
  const div=document.createElement("div");div.className="storeRow";
  function cell(text,cls){const t=document.createElement("span");t.textContent=text;if(cls)t.className=cls;div.append(t);}
  cell(p.icon+" "+p.name,"storeItem");cell(String(q[i]),"storeStock");cell(String(s[p.id]),"storePlayer");
  for(const [label,d,id] of [["Взять",1,"take"],["Положить",-1,"put"]]){
   const b=document.createElement("button");b.id=id+"-"+p.id;b.textContent=label;b.setAttribute("aria-label",label+" · "+p.name);
   b.disabled=(d===1?q[i]:s[p.id])===0;b.onclick=()=>roomTransfer(i,d,transferAmount);
   div.append(b);
  }
  entries.append(div);
 });
}
function setupStorage(){
 for(const [id,d] of [["storePlus",1],["storeMinus",-1]])$(id).onclick=()=>{transferAmount=clamp((transferAmount==="all"?1:transferAmount)+d,1,99);redrawStorage()};
 $("storeAll").onclick=()=>{transferAmount=transferAmount==="all"?1:"all";redrawStorage()};
 $("storeClose").onclick=dismissStorage;
}
function interiorActions(i){
 const room=interior(i),options=[],actor=s.p;
 function near(point,label,fn,r,through=false){
  const d=dist(actor,point);
  if(d<=r&&(through||insideSight(room,actor,point)))options.push({label,fn,d});
 }
 near(room.exit,"Выйти наружу",()=>{
  Object.assign(s.p,doors(i));if(s.companion)Object.assign(s.companion,doors(i));s.hidden=-1;s.hurt=1;
 },17);
 near({x:room.dx,y:room.dy},doorOpen(room)?"Закрыть дверь":"Открыть дверь",()=>toggleRoomDoor(room),21,true);
 for(const f of room.containers)near(f.point,"Открыть · "+f.label,()=>beginStorage(room,f.slot),24);
 if(i===0&&s.looted.includes(0)&&!s.parts&&!s.generator&&!edits(room)?.salvaged&&stock(room,"bench")[2]+stock(room,"spares")[2]===0){
  const pump=room.fixtures.find(f=>f.kind==="machine");
  near(pump.point,"Снять деталь с насоса",()=>{
   const next={...s,parts:s.parts+1};setRoomEdit(next,room,{salvaged:true});
   if(commitWorld(next))say("Разобран старый насос: деталь +1");
  },17);
 }
 return options.sort((a,b)=>a.d-b.d);
}
