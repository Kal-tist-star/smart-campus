<template>
  <canvas ref="surface" aria-hidden="true" />
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount, watch } from 'vue'
const props = defineProps({ paused: Boolean })
const surface = ref(null)
let dispose
onMounted(() => {
 const canvas = surface.value
 const ctx = canvas.getContext('2d')
 if (!ctx) return
 // 在低分辨率画布绘制随风变化的树影，建筑照片保持静止。
let w,h,seed=152,elapsed=0,last=0,frame=0
const rand=()=> (seed=seed*16807%2147483647)/2147483647
const groups=Array.from({length:canvas.clientHeight<300?32:100},(_,i)=>({
 x:rand()*1.25-.15,y:rand(),phase:rand()*6,
 leaves:Array.from({length:30},()=>[rand()-.5,rand()-.5,rand()*3,rand()*.6+.5])
}))
const dust=Array.from({length:68},()=>[rand(),rand(),rand(),rand()*6])
const shade=document.createElement('canvas'),g=shade.getContext('2d')
function resize(){
 if(!canvas.clientWidth || !canvas.clientHeight) return
 w=canvas.width=Math.min(canvas.clientWidth*devicePixelRatio,1280)
 h=canvas.height=Math.round(w*canvas.clientHeight/canvas.clientWidth)
 shade.width=Math.round(w/3);shade.height=Math.round(h/3)
 draw(elapsed)
}
function draw(t){
 const sw=shade.width,sh=shade.height,u=Math.min(Math.max(sw,sh)*.115,sh*.32)
 const breeze=Math.sin(t*1.35)+.46*Math.sin(t*2.61)
 g.clearRect(0,0,sw,sh);g.fillStyle='#10182a';g.beginPath()
 for(const a of groups){
  const wind=(breeze+Math.sin(t*1.8+a.phase))*u*.14
  const x=a.x*sw+wind,y=a.y*sh+wind*.42
  for(const [dx,dy,rot,r] of a.leaves){
   const b=rot+.45*Math.sin(t*2.2+a.phase+dx*3)
   const px=x+dx*u*1.6+dy*wind,py=y+dy*u+dx*wind*.5
   g.moveTo(px+Math.cos(b)*u*.105*r,py+Math.sin(b)*u*.105*r)
   g.ellipse(px,py,u*.105*r,u*.049*r,b,0,Math.PI*2)
  }
 }
 g.fill()
 ctx.clearRect(0,0,w,h)
 ctx.save()
 ctx.filter='blur('+Math.max(3,w*.004)+'px)'
 ctx.globalAlpha=.32
 ctx.drawImage(shade,-18,-18,w+36,h+36)
 ctx.restore()
 const sx=w*(.235+.011*breeze),sy=h*.155,glow=.65+.18*Math.sin(t*1.85)+.12*Math.sin(t*3.4)
 ctx.save();ctx.globalCompositeOperation='screen'
 let grad=ctx.createRadialGradient(sx,sy,0,sx,sy,w*.48)
 ;[[0,'#fffbd9'],[.045,'#ffe6a9bb'],[.24,'#ffbe6755'],[1,'#ffb86b00']].forEach(([x,c])=>grad.addColorStop(x,c))
 ctx.globalAlpha=glow;ctx.fillStyle=grad;ctx.fillRect(0,0,w,h)
 ctx.translate(sx,sy)
 for(let i=0;i<9;i++){
  ctx.save();ctx.rotate(.36+i*.19+.027*Math.sin(t+i));ctx.scale(h*.76,h*(.018+.015*Math.sin(i*3.8)))
  let ray=ctx.createRadialGradient(0,0,0,0,0,1)
  ray.addColorStop(0,'#ffdf9b');ray.addColorStop(1,'#ffe8bb00')
  ctx.globalAlpha=.13+.095*Math.sin(i*7+t*1.9)
  ctx.fillStyle=ray;ctx.fillRect(0,-1,1,2);ctx.restore()
 }
 ctx.restore()
 for(const [x,y,z,p] of dust){
  const px=((x+t*.009*(z+.4))%1)*w+12*Math.sin(t+p),py=y*h+18*Math.sin(.58*t+p)
  ctx.globalAlpha=(.22+.21*Math.sin(t*1.6+p))*Math.max(0,1-Math.abs(px/w-.24))
  ctx.fillStyle='#fff6c9';ctx.beginPath();ctx.arc(px,py,.5+z*1.65,0,7);ctx.fill()
 }
 ctx.globalAlpha=1
}

 let visible = true
 function tick(now) {
   if (now-last >= 40) {
     elapsed += Math.min(100,now-last)/1000
     last = now
     draw(elapsed)
   }
   frame = requestAnimationFrame(tick)
 }
 function sync() {
   cancelAnimationFrame(frame)
   last = performance.now()
   if (visible && !document.hidden && !props.paused) frame = requestAnimationFrame(tick)
 }
 const size = new ResizeObserver(resize)
 const view = new IntersectionObserver(([entry]) => {
    visible = entry.isIntersecting
    sync()
 })
 size.observe(canvas)
 view.observe(canvas)
 document.addEventListener('visibilitychange',sync)
 const stop = watch(() => props.paused,sync)
 dispose = () => {
   stop()
   cancelAnimationFrame(frame)
   size.disconnect()
   view.disconnect()
   document.removeEventListener('visibilitychange',sync)
 }
})
onBeforeUnmount(() => dispose?.())
</script>
<style scoped>
canvas { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; }
</style>
