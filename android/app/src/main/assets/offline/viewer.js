/* AngleForge static GLB reader. No dependencies, network assets or Java bridge. */
"use strict";
const canvas=document.getElementById("canvas"), message=document.getElementById("message"), stat=document.getElementById("stat");
const fail=m=>{throw new Error(m)}, assert=(ok,m)=>{if(!ok)fail(m)};
const clamp=(v,a,b)=>Math.max(a,Math.min(b,v)), norm=v=>{const n=Math.hypot(...v)||1;return v.map(x=>x/n)};
const cross=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]], dot=(a,b)=>a.reduce((s,x,i)=>s+x*b[i],0);
const identity=()=>[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1];
function mult(a,b){const r=Array(16).fill(0);for(let c=0;c<4;c++)for(let row=0;row<4;row++)for(let k=0;k<4;k++)r[c*4+row]+=a[k*4+row]*b[c*4+k];return r}
function matrix(n){
 if(n.matrix){assert(n.matrix.length===16&&n.matrix.every(Number.isFinite),"Invalid node matrix");return n.matrix}
 const t=n.translation||[0,0,0],s=n.scale||[1,1,1],q=n.rotation||[0,0,0,1];assert(t.length===3&&s.length===3&&q.length===4&&[...t,...s,...q].every(Number.isFinite),"Invalid node transform");
 const [x,y,z,w]=norm(q);return [(1-2*(y*y+z*z))*s[0],2*(x*y+z*w)*s[0],2*(x*z-y*w)*s[0],0,2*(x*y-z*w)*s[1],(1-2*(x*x+z*z))*s[1],2*(y*z+x*w)*s[1],0,2*(x*z+y*w)*s[2],2*(y*z-x*w)*s[2],(1-2*(x*x+y*y))*s[2],0,...t,1]
}
function point(m,x,y,z){return [m[0]*x+m[4]*y+m[8]*z+m[12],m[1]*x+m[5]*y+m[9]*z+m[13],m[2]*x+m[6]*y+m[10]*z+m[14]]}
function normalMatrix(m){const a=m.slice(0,3),b=m.slice(4,7),c=m.slice(8,11),d=dot(a,cross(b,c));assert(Math.abs(d)>1e-12,"Invalid node scale");return [...cross(b,c),...cross(c,a),...cross(a,b)].map(x=>x/d)}
function parse(buf){
 assert(buf.byteLength>=28&&buf.byteLength<=64*1024*1024,"GLB size must be under 64 MiB");
 const d=new DataView(buf);assert(d.getUint32(0,true)===0x46546c67&&d.getUint32(4,true)===2&&d.getUint32(8,true)===buf.byteLength,"Not a complete glTF 2.0 GLB");
 let j=null,bin=null;for(let at=12;at<buf.byteLength;){assert(at+8<=buf.byteLength,"Truncated GLB chunk");const n=d.getUint32(at,true),type=d.getUint32(at+4,true);at+=8;assert(n%4===0&&at+n<=buf.byteLength,"Invalid GLB chunk");
 if(type===0x4e4f534a){assert(!j&&at===20&&n<=4*1024*1024,"Invalid GLB JSON");j=JSON.parse(new TextDecoder().decode(new Uint8Array(buf,at,n)))}
 else if(type===0x004e4942){assert(j&&!bin,"Invalid GLB binary chunk");bin=new Uint8Array(buf,at,n)}
 at+=n}
 assert(j&&bin&&j.asset?.version==="2.0","Missing glTF data");assert(j.buffers?.length===1&&!j.buffers[0].uri&&Number.isInteger(j.buffers[0].byteLength)&&j.buffers[0].byteLength<=bin.byteLength&&bin.byteLength-j.buffers[0].byteLength<=3,"Only self-contained GLBs are supported");
 assert(!(j.extensionsRequired||[]).some(x=>x!=="KHR_materials_unlit"),"Compressed or extended GLBs are not supported");
 assert(!(j.images||[]).some(i=>i.uri||!Number.isInteger(i.bufferView)),"External images are not supported");
 function view(i){const v=j.bufferViews?.[i];assert(v&&v.buffer===0,"Invalid buffer view");const o=v.byteOffset||0,l=v.byteLength;assert(Number.isInteger(o)&&Number.isInteger(l)&&o>=0&&l>=0&&o+l<=j.buffers[0].byteLength,"Buffer out of bounds");return {v,data:new DataView(bin.buffer,bin.byteOffset+o,l),bytes:new Uint8Array(bin.buffer,bin.byteOffset+o,l)}}
 const sizes={5120:1,5121:1,5122:2,5123:2,5125:4,5126:4},components={SCALAR:1,VEC2:2,VEC3:3,VEC4:4};
 function accessor(i,kind,expected){
  const a=j.accessors?.[i];assert(a&&!a.sparse&&components[a.type]&&sizes[a.componentType]&&Number.isInteger(a.count)&&a.count>0&&a.count<=6000000,"Unsupported accessor");
  const c=components[a.type],size=sizes[a.componentType],{v,data}=view(a.bufferView),stride=v.byteStride||c*size,off=a.byteOffset||0;
  assert(Number.isInteger(stride)&&Number.isInteger(off)&&stride>=c*size&&off>=0&&off+(a.count-1)*stride+c*size<=data.byteLength,"Accessor out of bounds");
  assert(!expected||a.type===expected,"Invalid attribute type");
  if(kind==="index")assert(a.type==="SCALAR"&&[5121,5123,5125].includes(a.componentType)&&!a.normalized,"Invalid indices");
  const out=kind==="index"?new Uint32Array(a.count):new Float32Array(a.count*c),read={5120:"getInt8",5121:"getUint8",5122:"getInt16",5123:"getUint16",5125:"getUint32",5126:"getFloat32"}[a.componentType];
  const max={5120:127,5121:255,5122:32767,5123:65535,5125:4294967295}[a.componentType];
  for(let k=0;k<a.count;k++)for(let z=0;z<c;z++){let x=data[read](off+k*stride+z*size,true);if(a.normalized&&max)x=Math.max(-1,x/max);assert(Number.isFinite(x),"Non-finite vertex attribute");out[k*c+z]=x}
  return {out,count:a.count,c}
 }
 return {j,view,accessor}
}
let gl,program,uniform,white,parts=[],angle=0,elev=.09,zoom=1,radius=1,center=[0,0,0],spinning=false,last=0,queued=false,ready=false;
function shader(type,source){const s=gl.createShader(type);gl.shaderSource(s,source);gl.compileShader(s);assert(gl.getShaderParameter(s,gl.COMPILE_STATUS),gl.getShaderInfoLog(s));return s}
function setup(){
 gl=canvas.getContext("webgl2",{alpha:false,antialias:true,powerPreference:"high-performance"});assert(gl,"WebGL 2 is not available on this device. Update Android System WebView or try another viewer.");
 program=gl.createProgram();
 gl.attachShader(program,shader(gl.VERTEX_SHADER,`#version 300 es
 layout(location=0) in vec3 position;layout(location=1) in vec3 normal;layout(location=2) in vec2 uv;layout(location=3) in vec4 color;
 uniform mat4 vp;out vec3 n;out vec2 tex;out vec4 col;
 void main(){gl_Position=vp*vec4(position,1);n=normal;tex=uv;col=color;}`));
 gl.attachShader(program,shader(gl.FRAGMENT_SHADER,`#version 300 es
 precision mediump float;in vec3 n;in vec2 tex;in vec4 col;uniform sampler2D image;uniform vec4 factor;uniform bool textured;uniform bool unlit;uniform bool cutout;uniform float cutoff;out vec4 frag;
 void main(){vec4 c=col*factor;if(textured)c*=texture(image,tex);if(cutout&&c.a<cutoff)discard;float light=unlit?1.0:0.68+0.32*max(0.0,dot(normalize(n),normalize(vec3(.45,.8,.55))));frag=vec4(c.rgb*light,1.0);}`));
 gl.linkProgram(program);assert(gl.getProgramParameter(program,gl.LINK_STATUS),gl.getProgramInfoLog(program));gl.useProgram(program);
 uniform=Object.fromEntries(["vp","image","factor","textured","unlit","cutout","cutoff"].map(k=>[k,gl.getUniformLocation(program,k)]));gl.uniform1i(uniform.image,0);white=gl.createTexture();gl.bindTexture(gl.TEXTURE_2D,white);gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,1,1,0,gl.RGBA,gl.UNSIGNED_BYTE,new Uint8Array([255,255,255,255]));gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,gl.NEAREST);gl.enable(gl.DEPTH_TEST);gl.clearColor(.064,.113,.153,1)
}
function attr(i,a,c){const b=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,b);gl.bufferData(gl.ARRAY_BUFFER,a,gl.STATIC_DRAW);gl.enableVertexAttribArray(i);gl.vertexAttribPointer(i,c,gl.FLOAT,false,0,0)}
function computedNormals(p,idx){const n=new Float32Array(p.length);for(let i=0;i<idx.length;i+=3){const a=idx[i]*3,b=idx[i+1]*3,c=idx[i+2]*3;const v=cross([p[b]-p[a],p[b+1]-p[a+1],p[b+2]-p[a+2]],[p[c]-p[a],p[c+1]-p[a+1],p[c+2]-p[a+2]]);for(const k of[a,b,c])for(let z=0;z<3;z++)n[k+z]+=v[z]}for(let i=0;i<n.length;i+=3)n.set(norm([n[i],n[i+1],n[i+2]]),i);return n}
async function load(buf){
 const {j,view,accessor}=parse(buf),textures=new Map(),lo=[Infinity,Infinity,Infinity],hi=[-Infinity,-Infinity,-Infinity];let triangles=0,vertices=0;
 async function tex(index){
  if(textures.has(index))return textures.get(index);
  const t=j.textures?.[index],im=j.images?.[t?.source];assert(im&&["image/png","image/jpeg"].includes(im.mimeType),"Only embedded PNG/JPEG textures are supported");
  const bytes=view(im.bufferView).bytes;
  const bitmap=await createImageBitmap(new Blob([bytes],{type:im.mimeType}),{imageOrientation:"none",premultiplyAlpha:"none",colorSpaceConversion:"none"});
  try{assert(bitmap.width<=Math.min(4096,gl.getParameter(gl.MAX_TEXTURE_SIZE))&&bitmap.height<=Math.min(4096,gl.getParameter(gl.MAX_TEXTURE_SIZE)),"Texture exceeds device limit (max 4096px)");
   const texture=gl.createTexture();gl.bindTexture(gl.TEXTURE_2D,texture);gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL,false);gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,bitmap);
   const s=j.samplers?.[t.sampler]||{};for(const [key,value,valid] of [[gl.TEXTURE_WRAP_S,s.wrapS||10497,[33071,33648,10497]],[gl.TEXTURE_WRAP_T,s.wrapT||10497,[33071,33648,10497]],[gl.TEXTURE_MAG_FILTER,s.magFilter||9729,[9728,9729]],[gl.TEXTURE_MIN_FILTER,s.minFilter||9987,[9728,9729,9984,9985,9986,9987]]]){assert(valid.includes(value),"Invalid texture sampler");gl.texParameteri(gl.TEXTURE_2D,key,value)}gl.generateMipmap(gl.TEXTURE_2D);textures.set(index,texture);return texture
  }finally{bitmap.close()}
 }
 let visited=0;
 async function node(i,parent,depth){
  assert(depth<64&&++visited<=256,"Scene is too complex");const n=j.nodes?.[i];assert(n&&!n.skin,"Skinned models are unsupported");const m=mult(parent,matrix(n));
  if(n.mesh!==undefined){const mesh=j.meshes?.[n.mesh];assert(mesh?.primitives?.length,"Missing mesh");for(const p of mesh.primitives){
   assert((p.mode??4)===4&&!p.targets&&!p.extensions?.KHR_draco_mesh_compression,"Only static triangle meshes are supported");
   const pa=accessor(p.attributes?.POSITION,"float","VEC3"),pos=pa.out,c=pa.count;vertices+=c;assert(vertices<=1000000&&parts.length<128,"Model is too complex (limit 1M vertices)");
   for(let k=0;k<pos.length;k+=3){const v=point(m,pos[k],pos[k+1],pos[k+2]);assert(v.every(Number.isFinite),"Invalid transformed position");pos.set(v,k);for(let z=0;z<3;z++){lo[z]=Math.min(lo[z],v[z]);hi[z]=Math.max(hi[z],v[z])}}
   const idx=p.indices===undefined?Uint32Array.from({length:c},(_,i)=>i):accessor(p.indices,"index","SCALAR").out;assert(idx.length%3===0&&idx.every(x=>x<c),"Invalid triangles");triangles+=idx.length/3;assert(triangles<=2000000,"Model exceeds 2M triangles");
   let normals;if(p.attributes.NORMAL!==undefined){const a=accessor(p.attributes.NORMAL,"float","VEC3");assert(a.count===c,"Invalid normals");normals=a.out;const nm=normalMatrix(m);for(let k=0;k<normals.length;k+=3){const [x,y,z]=normals.subarray(k,k+3);normals.set(norm([nm[0]*x+nm[3]*y+nm[6]*z,nm[1]*x+nm[4]*y+nm[7]*z,nm[2]*x+nm[5]*y+nm[8]*z]),k)} }else normals=computedNormals(pos,idx);
   let uv=null,colors=null,texObj=null;const mat=j.materials?.[p.material]||{},pbr=mat.pbrMetallicRoughness||{},bt=pbr.baseColorTexture,factor=pbr.baseColorFactor||[1,1,1,1];assert(factor.length===4&&factor.every(Number.isFinite),"Invalid material");
   if(bt){assert((bt.texCoord||0)===0&&p.attributes.TEXCOORD_0!==undefined,"Unsupported texture UV set");const a=accessor(p.attributes.TEXCOORD_0,"float","VEC2");assert(a.count===c,"Invalid UVs");uv=a.out;texObj=await tex(bt.index)}
   if(p.attributes.COLOR_0!==undefined){const a=accessor(p.attributes.COLOR_0,"float");assert(a.count===c&&(a.c===3||a.c===4),"Invalid colors");colors=a}
   const vao=gl.createVertexArray();gl.bindVertexArray(vao);attr(0,pos,3);attr(1,normals,3);if(uv)attr(2,uv,2);if(colors)attr(3,colors.out,colors.c);
   const ib=gl.createBuffer();gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,ib);gl.bufferData(gl.ELEMENT_ARRAY_BUFFER,idx,gl.STATIC_DRAW);
   parts.push({vao,count:idx.length,texture:texObj,factor:texObj||colors?factor:(p.material===undefined?[.72,.78,.79,1]:factor),color:!!colors,uv:!!uv,unlit:!!mat.extensions?.KHR_materials_unlit,cutout:mat.alphaMode==="MASK",cutoff:mat.alphaCutoff??.5});
  }}
  for(const child of n.children||[])await node(child,m,depth+1)
 }
 const scene=j.scenes?.[j.scene||0];assert(scene?.nodes?.length,"No default mesh scene");for(const i of scene.nodes)await node(i,identity(),0);assert(triangles>0,"No triangles found");
 center=lo.map((v,i)=>(v+hi[i])/2);radius=Math.hypot(...hi.map((v,i)=>(v-lo[i])/2));assert(Number.isFinite(radius)&&radius>1e-9,"Invalid mesh bounds");stat.textContent=triangles.toLocaleString()+" triangles";message.textContent="";ready=true;draw()
}
function look(eye,target){const z=norm(eye.map((x,i)=>x-target[i])),x=norm(cross([0,1,0],z)),y=cross(z,x);return [x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1]}
function draw(){
 queued=false;if(!ready||gl.isContextLost())return;const now=performance.now();if(spinning)angle+=(Math.min(now-last,50)/1000)*.55;last=now;
 const dpr=Math.min(devicePixelRatio||1,2),w=Math.max(1,Math.round(canvas.clientWidth*dpr)),h=Math.max(1,Math.round(canvas.clientHeight*dpr));if(canvas.width!==w||canvas.height!==h){canvas.width=w;canvas.height=h}gl.viewport(0,0,w,h);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
 const aspect=w/h,fov=.72,dist=radius*3.3/Math.min(1,aspect)/zoom,near=Math.max(radius*.005,dist-radius*1.5),far=dist+radius*4,ff=1/Math.tan(fov/2);
 const eye=[center[0]+dist*Math.cos(elev)*Math.sin(angle),center[1]+dist*Math.sin(elev),center[2]+dist*Math.cos(elev)*Math.cos(angle)];
 const proj=[ff/aspect,0,0,0,0,ff,0,0,0,0,(far+near)/(near-far),-1,0,0,2*far*near/(near-far),0];gl.uniformMatrix4fv(uniform.vp,false,mult(proj,look(eye,center)));
 for(const p of parts){gl.bindVertexArray(p.vao);if(!p.color)gl.vertexAttrib4f(3,1,1,1,1);if(!p.uv)gl.vertexAttrib2f(2,0,0);gl.bindTexture(gl.TEXTURE_2D,p.texture||white);gl.uniform4fv(uniform.factor,p.factor);gl.uniform1i(uniform.textured,!!p.texture);gl.uniform1i(uniform.unlit,p.unlit);gl.uniform1i(uniform.cutout,p.cutout);gl.uniform1f(uniform.cutoff,p.cutoff);gl.drawElements(gl.TRIANGLES,p.count,gl.UNSIGNED_INT,0)}
 if(spinning)requestDraw()
}
function requestDraw(){if(ready&&!queued){queued=true;requestAnimationFrame(draw)}}
function changeZoom(f){zoom=clamp(zoom*f,.5,2.5);requestDraw()}
const pointers=new Map();let pinch=0;
canvas.addEventListener("pointerdown",e=>{canvas.setPointerCapture(e.pointerId);pointers.set(e.pointerId,[e.clientX,e.clientY]);if(pointers.size===2){const [a,b]=[...pointers.values()];pinch=Math.hypot(a[0]-b[0],a[1]-b[1])}});
canvas.addEventListener("pointermove",e=>{const prev=pointers.get(e.pointerId);if(!prev)return;const now=[e.clientX,e.clientY];pointers.set(e.pointerId,now);if(pointers.size===1){angle-=(now[0]-prev[0])*.012;elev=clamp(elev+(now[1]-prev[1])*.012,-1.45,1.45);requestDraw()}else if(pointers.size===2){const [a,b]=[...pointers.values()],v=Math.hypot(a[0]-b[0],a[1]-b[1]);if(pinch>0)changeZoom(v/pinch);pinch=v}});
for(const event of["pointerup","pointercancel","lostpointercapture"])canvas.addEventListener(event,e=>{pointers.delete(e.pointerId);pinch=0});
canvas.addEventListener("wheel",e=>{e.preventDefault();changeZoom(Math.exp(-e.deltaY*.001))},{passive:false});
canvas.addEventListener("keydown",e=>{if(e.key==="ArrowLeft")angle+=.2;else if(e.key==="ArrowRight")angle-=.2;else if(e.key==="ArrowUp")elev=clamp(elev+.15,-1.45,1.45);else if(e.key==="ArrowDown")elev=clamp(elev-.15,-1.45,1.45);else return;e.preventDefault();requestDraw()});
document.getElementById("reset").onclick=()=>{angle=0;elev=.09;zoom=1;spinning=false;document.getElementById("spin").setAttribute("aria-pressed","false");requestDraw()};
document.getElementById("spin").onclick=e=>{spinning=!spinning;e.currentTarget.setAttribute("aria-pressed",String(spinning));last=performance.now();requestDraw()};
document.getElementById("plus").onclick=()=>changeZoom(1.18);document.getElementById("minus").onclick=()=>changeZoom(1/1.18);
window.addEventListener("resize",requestDraw);canvas.addEventListener("webglcontextlost",e=>{e.preventDefault();ready=false;message.textContent="Graphics memory was reset. Reopen this model to continue."});
(async()=>{try{setup();const res=await fetch("model.glb",{cache:"no-store"});assert(res.ok,"Could not open local model");await load(await res.arrayBuffer())}catch(e){ready=false;message.textContent="Unable to preview this GLB.\n"+(e.message||"Unknown graphics error");console.error(e)}})();
