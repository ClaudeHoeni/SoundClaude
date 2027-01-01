// Liest Frage und Antworten vor, mit der Stimme des Handys. VORLESEN.setz bekommt nach jedem Zeichnen alle Karten, die gerade vorgelesen werden dürfen.
// Private Texte (Familienrunde) gehen nur an Stimmen auf dem Gerät, nie an Stimmen, die der Browser aus dem Netz holt.
const VORLESEN=(()=>{const T=window.speechSynthesis;let aktiv='',R=[];if(!T)return{setz(){}};
T.getVoices();addEventListener('pagehide',()=>stopp());document.addEventListener('visibilitychange',()=>document.hidden&&stopp());
const stopp=()=>{aktiv='';R=[];T.cancel();malen()};
const malen=()=>document.querySelectorAll('.vorl').forEach(b=>{const an=b.dataset.text===aktiv;b.lastChild.textContent=an?'Stopp':'Vorlesen';b.setAttribute('aria-pressed',an)});
const los=(k,W,privat)=>{stopp();const V=T.getVoices(),D=V.filter(v=>/^de/i.test(v.lang)),s=D.find(v=>v.localService&&v.default)||D.find(v=>v.localService)||(privat?null:D[0]);
if(V.length&&!s)return false;aktiv=k;R=W.map(t=>{const u=new SpeechSynthesisUtterance(t);u.lang='de-DE';u.rate=.9;if(s)u.voice=s;return u});
const ende=()=>{if(aktiv===k&&R.length){aktiv='';R=[];malen()}},mein=R;R.at(-1).onend=()=>mein===R&&ende();R.forEach(u=>{u.onerror=()=>mein===R&&ende();T.speak(u)});malen();return true};
return{setz(L,privat){let da=false;for(const[karte,texte]of L){const W=texte.map(t=>t.replace(/[„“”]/g,'').replace(/…/g,', ').replace(/\s+/g,' ').trim()).filter(t=>/[\p{L}\d]/u.test(t)),k=W.join('|');if(!W.length||karte.querySelector(':scope>.vorl'))continue;
da||=k===aktiv;const b=document.createElement('button');b.type='button';b.className='vorl';b.dataset.text=k;
b.innerHTML='<svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true"><path d="M3 9h4l6-5v16l-6-5H3z" fill="currentColor"/><path d="M16 8.5a5 5 0 0 1 0 7M18.5 6a8.5 8.5 0 0 1 0 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg><span></span>';
b.onclick=()=>{if(aktiv===k)return stopp();if(!los(k,W,privat)){b.lastChild.textContent='Keine deutsche Stimme';b.disabled=true}};karte.prepend(b)}
if(aktiv&&!da)stopp();else malen()}}})();
document.head.insertAdjacentHTML('beforeend','<style>.vorl{position:absolute;top:10px;right:12px;width:auto!important;min-height:44px!important;padding:.2rem .7rem!important;display:inline-flex!important;align-items:center;gap:.35rem;font-size:.95rem!important;font-weight:700;background:none!important;color:#8a1f45!important;border:2px solid #8a1f45!important;border-radius:999px!important}.vorl[aria-pressed=true]{background:#8a1f45!important;color:#fff!important}:has(>.vorl){position:relative}.vorl+*{padding-right:8.2rem;min-height:36px}</style>');
