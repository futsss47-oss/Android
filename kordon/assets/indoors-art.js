"use strict";
const INSIDE_TINT={
 home:{base:"#8f7856",warm:"#b49c73",trim:"#57462f",wall:"#d7bb8b",light:"#ffe2a5"},
 shop:{base:"#888478",warm:"#aaa995",trim:"#5a5a51",wall:"#bdc4ad",light:"#fff3d4"},
 work:{base:"#7b7869",warm:"#908371",trim:"#4c5148",wall:"#aab09c",light:"#ffe6bc"}
};
function textureFloor(c,box,kind,seed){
 const [x,y,w,h]=box;if(w<=0||h<=0)return;
 const tone=kind==="boards"?"#af9064":kind==="tiles"?"#a5a394":kind==="stock"?"#737163":"#818170";
 rect(c,x,y,w,h,tone);c.save();c.beginPath();c.rect(x,y,w,h);c.clip();
 if(kind==="boards"){
  for(let i=0;i<Math.ceil(h/4.5);i++){
   const h1=rng(seed,i,805),y1=y+i*4.5,c1=h1>.65?"#c3a475":h1<.25?"#94744f":"#ae8b61";
   rect(c,x,y1,w,4.2,c1);line(c,x,y1,x+w,y1,"#674f3e8c",.7);line(c,x,y1+1,x+w,y1+1,"#dcc49794",.42);
   for(let j=0;j<w/17;j++){
    const len=2+rng(seed,i*100+j,822)*10,k=x+j*18+rng(i,j,821)*6;
    line(c,k,y1+2,k+len,y1+2,h1>.5?"#75634b47":"#6c503e6b",.45);
   }
   for(let z=(i%2?7:19);z<w;z+=33)line(c,x+z,y1,x+z,y1+4,"#65543b73",.66);
  }
 }else if(kind==="tiles"){
  for(let j=0;j<h/8;j++)for(let i=0;i<w/8;i++){
   const r=rng(seed+i,j,330),z=(i+j)%2;
   rect(c,x+i*8,y+j*8,7.8,7.8,z?"#b4b1a0":r>.3?"#8b8e80":"#929585");
   rect(c,x+i*8,y+j*8,7.8,.65,"#d1cfb9a2");
  }
 }else{
  c.globalAlpha=.31;rect(c,x,y,w,h,texture("asphalt",.27));c.globalAlpha=1;
  for(let i=0;i<Math.ceil(w*h/155);i++){
   const a=x+rng(seed,i,411)*w,b=y+rng(seed,i,415)*h;
   oval(c,a,b,1.9+rng(i,seed,477)*3.1,.55+rng(i,seed,471)*1.5,kind==="stock"?"#40392d34":"#32382d42");
  }
  for(const [a,b] of [[x+w*.21,y+h*.63],[x+w*.79,y+h*.21]]){
   line(c,a,b,a+w*.17,b+h*.15,"#393b3383",.64);
   line(c,a+w*.08,b+h*.08,a+w*.13,b+h*.06,"#42494082",.58);
  }
 }
 c.restore();
}
function furniture(c,f){
 const [x,y,w,h]=f.box,t=f.kind;
 rect(c,x+1.6,y+2.7,w+1,h+1,"#19261b76");
 rect(c,x,y,w,h,"#413a2e");
 const [px,py]=[x+1,y+1];
 if(t==="bed"){
  rect(c,px,py,w-2,h-2,"#a3a68a");rect(c,px,py+1,w*.26,h-3,"#ebe3c3");
  rect(c,x+w*.31,y+2,w*.65,h-4,"#93664e");for(let j=y+3;j<y+h-2;j+=2.9)line(c,x+w*.31,j,x+w-2,j,"#503f36a1",.5);
 }else if(t==="fridge"||t==="cooler"){
  rect(c,px,py,w-2,h-2,"#b2c2b5");rect(c,px,py,w-2,h*.33,"#d3d8c6");
  line(c,px,y+h*.38,x+w-1,y+h*.38,"#586964",1.3);line(c,x+w-3,y+h*.46,x+w-3,y+h*.69,"#e8e4d8",1.2);
  if(t==="cooler")rect(c,x+3,y+3,w-6,h-6,"#588b927d");
 }else if(t==="cabinet"||t==="dresser"){
  rect(c,px,py,w-2,h-2,t==="cabinet"?"#768c7b":"#967c58");
  for(let i=1;i<4;i++){const y1=y+h*i/4;line(c,px,y1,x+w-1,y1,t==="cabinet"?"#43584d":"#57442c",.8);
   rect(c,x+w*.37,y1-1,w*.26,.58,"#cfbb8f");}
 }else if(t==="shelves"||t==="crate"||t==="crates"){
  rect(c,px,py,w-2,h-2,"#826c4d");
  for(let j=1;j<=3;j++)line(c,x+1,y+j*h/4,x+w-1,y+j*h/4,"#423b2f",.9);
  for(let j=0;j<5;j++){const v=x+2+j*(w-4)/5;rect(c,v,y+2+(j%3)*h*.18,Math.max(1,w*.09),h*.26,["#bd9b61","#a36c51","#6d7f63"][j%3]);}
  if(t==="crate")line(c,x+1,y+1,x+w-1,y+h-1,"#d5af747b",1);
 }else if(t==="bench"||t==="counter"||t==="table"){
  rect(c,px,py,w-2,h-2,t==="counter"?"#b9bbae":"#a27f58");
  for(let j=1;j<h-1;j+=2.8)line(c,x+1,y+j,x+w-1,y+j,"#4e4b372a",.8);
  if(t==="bench"){
   for(let j=0;j<5;j++){const q=x+4+j*(w-9)/5;
    line(c,q,y+3+(j%2),q+3.1,y+h*.68,"#687873",1.4);oval(c,q,y+3+(j%2),1.2,.95,"#d2d3bb");
   }
  }else if(t==="table"){oval(c,x+w*.62,y+h*.48,3.8,3.2,"#dac9a8");oval(c,x+w*.62,y+h*.48,1.7,1.5,"#76694e");}
 }else if(t==="tyres"){
  rect(c,px,py,w-2,h-2,"#574d40");
  for(const i of [0,1]){oval(c,x+w*(.3+.38*i),y+h*.5,w*.19,h*.43,"#252f2c");oval(c,x+w*(.3+.38*i),y+h*.5,w*.09,h*.21,"#636c60");}
 }else if(t==="machine"){
  rect(c,px,py,w-2,h-2,"#637a6d");
  rect(c,x+3,y+3,w-6,h-7,"#91aa97");rect(c,x+w*.55,y+h*.4,w*.28,h*.4,"#586d5e");
  for(let j=0;j<3;j++)oval(c,x+5+j*3,y+h-3,1,1,j===2?"#b27b58":"#ddbd85");
 }else rect(c,px,py,w-2,h-2,"#977b56");
}
function trimRoom(c,room,color){
 for(const [x,y,w,h] of room.walls){
  rect(c,x+1.2,y+2.5,w+1.2,h+1,"#2c32297f");
  rect(c,x,y,w,h,color.trim);rect(c,x+.6,y+.55,Math.max(1,w-1.2),Math.max(1,h-1.2),color.wall);
 }
 const [a,b,w,h]=room.door,open=doorOpen(room);
 if(open){
  rect(c,a,b,w,h,"#b697675f");
  const x=room.vert?a+w*.5:a+.7,y=room.vert?b+.7:b+h*.5;
  if(room.vert){rect(c,x,y,15,2.1,"#675339");rect(c,x+11,y-1,2.3,1.4,"#d1a96c");}
  else {rect(c,x,y,2.1,15,"#675339");rect(c,x-1,y+11,1.4,2.3,"#d1a96c");}
 }else{
  rect(c,a,b,w,h,"#745b40");rect(c,a+.6,b+.65,Math.max(.5,w-1.2),Math.max(.5,h-1.3),"#a78e64");
  if(room.vert)rect(c,a+w-1.6,b+h*.75,1.6,2.4,"#eab670");else rect(c,a+w*.75,b+h-1.6,2.4,1.6,"#eab670");
 }
}
function paintInterior(room){
 const c=ctx,b=room.b,t=INSIDE_TINT[room.type],[x,y,w,h]=room.floor;
 rect(c,b.x-1,b.y-1,b.w+2,b.h+2,"#352f27");
 rect(c,b.x,b.y,b.w,b.h,t.trim);
 rect(c,x,y,w,h,"#222923"); // Anything beyond the visible polygon is not presented as seen.
 const spot=insideVisible(room,s.p);
 c.save();c.beginPath();spot.forEach(([a,b],i)=>i?c.lineTo(a,b):c.moveTo(a,b));c.closePath();c.clip();
 if(room.vert){
  textureFloor(c,[x,y,room.dx-x,h],room.src.floors[0],room.i);
  textureFloor(c,[room.dx,y,x+w-room.dx,h],room.src.floors[1],room.i+40);
 }else{
  textureFloor(c,[x,y,w,room.dy-y],room.src.floors[1],room.i+30);
  textureFloor(c,[x,room.dy,w,y+h-room.dy],room.src.floors[0],room.i);
 }
 for(const f of room.fixtures)furniture(c,f);
 const g=c.createRadialGradient(s.p.x-10,s.p.y-14,4,s.p.x,s.p.y,Math.max(w,h)*.70);
 g.addColorStop(0,t.light+"42");g.addColorStop(.58,"#b6a47817");g.addColorStop(1,"#30271d52");
 rect(c,x,y,w,h,g);
 c.restore();
 trimRoom(c,room,t);
 line(c,x,y,x+w,y,t.wall,1.4);line(c,x,y,x,y+h,t.wall,1.1);line(c,x+w,y,x+w,y+h,t.wall,1);line(c,x,y+h,x+w,y+h,t.wall,1);
 rect(c,room.exit.x-9,y+h-1.2,18,3.5,"#cfb37a");
 for(const f of room.containers){
  if(dist(f.point,s.p)>33||!insideSight(room,s.p,f.point))continue;
  const [a,b,w,h]=f.box;c.strokeStyle="#f1d48ab9";c.lineWidth=.9;c.strokeRect(a-.7,b-.7,w+1.4,h+1.4);
 }
 if(dist(s.p,room.exit)<32&&insideSight(room,s.p,room.exit))label(room.exit.x,room.exit.y+21,"Выход");
}
