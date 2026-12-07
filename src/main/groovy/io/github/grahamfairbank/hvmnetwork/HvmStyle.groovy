package io.github.grahamfairbank.hvmnetwork

/**
 * The tabs' stylesheet, scoped to .hvmnet, put inline in each tab template (Morpheus keeps a tab's style element;
 * same pattern as the owner's VM Tune-Up plugin). Colors follow the approved mockups v0.6. The tab draws its own
 * light surface, so it reads the same in Morpheus's light and dark themes (the lab runs dark). Status is never shown by
 * color alone: every square has a text next to it.
 */
class HvmStyle {
	static final String CSS = '''
.hvmnet{--ink:#1b2430;--mute:#5b6675;--line:#dfe3e8;--soft:#f4f6f8;--teal:#0f7b6c;--teal-d:#0a4f46;--amber:#7a3a06;--amber-bg:#fdf6e7;--orange:#f59e0b;--dark:#18212d;color:var(--ink);background:#f4f6f8;font-size:14px;line-height:1.45;padding:16px;border-radius:8px;color-scheme:light}
.hvmnet :where(table,td,p,span,div,b,label,h3,h4){color:inherit}
.hvmnet :where(a){color:var(--teal-d)}
.hvmnet *{box-sizing:border-box}
.hvmnet-muted{color:var(--mute)}
.hvmnet-small{font-size:12px;color:var(--mute)}
.hvmnet-head{display:flex;flex-wrap:wrap;align-items:center;gap:10px 18px;margin-bottom:12px}
.hvmnet-head h3{margin:0;font-size:18px;font-weight:700;text-transform:none}
.hvmnet,.hvmnet a,.hvmnet b,.hvmnet td{text-transform:none}
.hvmnet-chip{display:inline-block;padding:2px 10px;border-radius:12px;font-size:12px;font-weight:600;background:#e6f3f0;color:var(--teal-d)}
.hvmnet-chip.warn{background:#fdecc8;color:var(--amber)}
.hvmnet-spacer{flex:1}
.hvmnet-btn{min-height:34px;padding:6px 14px;border-radius:6px;border:1px solid var(--teal);background:#fff;color:var(--teal-d);font-weight:600;font-size:13px;cursor:pointer}
.hvmnet-btn:hover{background:#eef7f5;color:var(--teal-d)}
.hvmnet-btn.primary:hover{background:var(--teal-d);color:#fff}
.hvmnet-btn:focus-visible,.hvmnet-vlan:focus-visible,.hvmnet input:focus-visible{outline:2px solid var(--teal);outline-offset:2px}
.hvmnet-btn.primary{background:var(--teal);color:#fff}
.hvmnet .hvmnet-btn:focus,.hvmnet .hvmnet-btn:active{background:#fff;color:var(--teal-d)}
.hvmnet .hvmnet-btn.primary:focus,.hvmnet .hvmnet-btn.primary:active{background:var(--teal);color:#fff}
.hvmnet-btn[disabled]{opacity:.5;cursor:default}
.hvmnet-btn.small{min-height:28px;padding:3px 10px;font-size:12px}
.hvmnet-bar{display:flex;flex-wrap:wrap;align-items:center;gap:8px 16px;margin-bottom:12px}
.hvmnet-legend{display:flex;flex-wrap:wrap;gap:4px 14px;font-size:12px;color:var(--mute);align-items:center}
.hvmnet-sq{display:inline-block;width:11px;height:11px;border-radius:3px;border:2px solid var(--teal);background:var(--teal);vertical-align:-1px;margin-right:5px}
.hvmnet-sq.some{background:var(--orange);border-color:var(--orange)}
.hvmnet-sq.none{background:#fff;border-color:#8a94a3}
.hvmnet-sq.unknown{background:#fff;border-color:#c5cbd3;border-style:dashed}
.hvmnet-layout{display:grid;grid-template-columns:220px minmax(0,1fr);gap:16px}
@media(max-width:900px){.hvmnet-layout{grid-template-columns:1fr}}
.hvmnet-side h4{margin:12px 0 6px;font-size:11px;font-weight:700;color:var(--mute);letter-spacing:.04em;text-transform:uppercase}
.hvmnet-vlan{display:flex;align-items:center;gap:8px;width:100%;text-align:left;border:0;border-radius:6px;padding:7px 10px;margin-bottom:4px;font-size:13px;font-weight:600;cursor:pointer;color:var(--ink)}
.hvmnet-vlan .box{width:14px;height:14px;border:2px solid currentColor;border-radius:3px;flex:none;background:#fff}
.hvmnet-vlan[aria-pressed="true"] .box{background:currentColor}
.hvmnet-vlan .vid{min-width:34px}
.hvmnet-vlan .name{font-weight:400;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.hvmnet input.hvmnet-search{width:100%;min-height:34px;padding:6px 10px;border:1px solid #c5cbd3;border-radius:6px;font-size:13px;margin-bottom:6px;background:#fff;color:var(--ink)}
.hvmnet input.hvmnet-search::placeholder{color:#6b7684}
.hvmnet-main{min-width:0;overflow-x:auto}
.hvmnet-corp{border:2px dashed #b5bcc6;border-radius:8px;padding:8px 14px;display:flex;flex-wrap:wrap;justify-content:space-between;gap:6px;font-size:12px;color:var(--mute)}
.hvmnet-corp b{color:var(--ink);font-size:14px}
.hvmnet-lanes{display:block}
.hvmnet-lanes text{font-size:12px}
.hvmnet-hosts{display:flex;gap:16px;align-items:flex-start}
.hvmnet-col{flex:0 0 360px;min-width:0}
.hvmnet-pills{display:flex;gap:8px;justify-content:space-around;margin:0 0 6px;min-height:34px}
.hvmnet-pill{display:inline-flex;align-items:center;gap:6px;padding:4px 14px;border:2px solid #c5cbd3;border-radius:16px;background:#fff;font-weight:600;font-size:13px;white-space:nowrap}
.hvmnet-pill.hit{border-color:var(--ink)}
.hvmnet-card{background:#fff;border:1px solid var(--line);border-radius:8px;overflow:hidden;margin-bottom:10px}
.hvmnet-card-head{display:flex;justify-content:space-between;align-items:center;padding:10px 12px;background:var(--dark);color:#fff}
.hvmnet-card-head a{color:#fff;font-weight:700;font-size:15px;text-decoration:underline}
.hvmnet-card-head label{display:flex;align-items:center;gap:6px;font-size:13px;cursor:pointer}
.hvmnet-card-head.dim{background:#8a94a3}
.hvmnet table.hvmnet-t{width:100%;border-collapse:collapse;font-size:13px}
.hvmnet-t th{text-align:left;font-size:11px;font-weight:600;color:var(--mute);padding:6px 8px;border-bottom:1px solid var(--line)}
.hvmnet-t td{padding:7px 8px;border-bottom:1px solid #eef0f3;vertical-align:top;background:#fff}
.hvmnet-t th{background:#fff}
.hvmnet-t td .ports{display:block;font-size:11px;color:var(--mute)}
.hvmnet-t tr.warn td{background:var(--amber-bg)}
.hvmnet-t td.num,.hvmnet-t th.num{white-space:nowrap}
.hvmnet-note{padding:8px 12px;font-size:12px;color:#414b58;background:var(--soft);border-top:1px solid var(--line)}
.hvmnet-note.warn{color:var(--amber)}
.hvmnet-foot{padding:8px 12px;font-size:12px;border-top:1px solid var(--line)}
.hvmnet-foot a,.hvmnet a.hvmnet-link{color:var(--teal-d);text-decoration:underline;cursor:pointer}
.hvmnet-vm{background:#fff;border:1px solid var(--line);border-radius:8px;padding:8px 12px;margin-bottom:8px}
.hvmnet-vm .top{display:flex;justify-content:space-between;gap:8px}
.hvmnet-vm .top a{font-weight:600;color:var(--teal-d)}
.hvmnet-vm .nic{font-size:12px;color:#414b58;display:flex;gap:10px;align-items:center}
.hvmnet-faded{opacity:.35}
.hvmnet-sw{display:inline-block;width:11px;height:11px;border-radius:3px;margin-right:6px;vertical-align:-1px}
.hvmnet-ports td .sub{display:block;font-size:12px;color:var(--mute)}
.hvmnet-ports td .sub.warn{color:var(--amber)}
.hvmnet-ports td .act{display:flex;flex-wrap:wrap;gap:6px}
.hvmnet-cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:12px;margin-top:12px}
.hvmnet-cardbox{background:#fff;border:1px solid var(--line);border-radius:8px;padding:14px 16px}
.hvmnet-cardbox .k{font-size:12px;color:var(--mute)}
.hvmnet-cardbox .v{font-weight:600;font-size:15px;margin-top:3px}
.hvmnet-cardbox .v.warn{color:var(--amber)}
.hvmnet-cardbox .d{font-size:12px;color:var(--mute);margin-top:3px}
.hvmnet-panel{background:#fff;border:1px solid var(--line);border-radius:8px;padding:14px 16px;margin-bottom:12px}
.hvmnet-panel h4{margin:0 0 8px;font-size:12px;font-weight:700;color:var(--mute);letter-spacing:.04em;text-transform:uppercase}
.hvmnet-res{font-weight:600}
.hvmnet-res.diff{color:var(--amber)}
.hvmnet-flow{display:grid;grid-template-columns:repeat(5,minmax(130px,1fr));gap:10px 28px;align-items:center;min-width:760px}
.hvmnet-flow .h{font-size:11px;font-weight:700;color:var(--mute);text-transform:uppercase;letter-spacing:.04em;text-align:center}
.hvmnet-node{position:relative;background:#fff;border:1px solid #c5cbd3;border-radius:8px;padding:10px;text-align:center;font-size:13px}
.hvmnet-node.vlan{border-width:2px}
.hvmnet-node:not(.last)::after{content:"";position:absolute;right:-24px;top:50%;width:20px;border-top:2px solid #425563}
.hvmnet-node .sub{display:block;font-size:12px;color:var(--mute)}
.hvmnet-err{padding:10px 12px;border-radius:6px;background:var(--amber-bg);color:var(--amber);margin:8px 0}
.hvmnet-busy{display:inline-block;width:10px;height:10px;border:2px solid var(--teal);border-right-color:transparent;border-radius:50%;animation:hvmnet-spin .8s linear infinite;vertical-align:-1px;margin-right:6px}
@keyframes hvmnet-spin{to{transform:rotate(360deg)}}
@media(prefers-reduced-motion:reduce){.hvmnet-busy{animation:none}}
'''
}
