package com.hermes.mobile.data

/** Local presentation only. No account, message or server-setting changes. */
internal enum class HermesWebAppearance(val label:String,val background:String,val surface:String,val text:String,val accent:String) {
    HERMES("Hermes · özgün", "#101323", "#1b2036", "#eeeefa", "#b5a5fa"),
    SIMPLE("Sade", "#171918", "#232724", "#edf2ee", "#91d5b6"),
    WARM("Sıcak", "#211c1a", "#302723", "#f5e9dd", "#e6af91"),
    NIGHT("Gece", "#090b0e", "#15191f", "#f1f3f5", "#a8c7fa"),
    SERVER("Sunucunun görünümü", "#101323", "#1b2036", "#eeeefa", "#b5a5fa");

    companion object {
        /** Phone layout for the user's own messages: small right-aligned bubble, quiet actions. */
        private val userMessageCss="""
            @media(max-width:768px) {
              [data-slot="aui_user-message-root"] .composer-human-message {width:fit-content!important;max-width:88%!important;margin-left:auto!important;border:0!important;border-radius:18px 18px 6px 18px!important;box-shadow:none!important;backdrop-filter:none!important;padding:7px 12px!important;font-size:14px!important}
              [data-slot="aui_user-message-root"] .composer-human-message.pr-9 {padding-right:12px!important}
              [data-slot="aui_user-touch-edit"],[data-slot="aui_user-touch-expand"] {width:32px!important;height:26px!important;min-width:32px!important;min-height:26px!important;opacity:.45}
              [data-slot="aui_user-message-root"] div:has(>[data-slot="aui_user-touch-edit"]) {padding-right:0!important}
              /* Stop / restore overlay: moved from on top of the text into the quiet action row under the bubble. */
              [data-slot="aui_user-message-root"] .composer-human-message+*+div.absolute,[data-slot="aui_user-message-root"] .composer-human-message~div.pointer-events-none.absolute {right:34px!important;bottom:0!important;background:transparent!important;padding:0!important}
              [data-slot="aui_user-message-root"] .composer-human-message~div.pointer-events-none.absolute>button {width:32px!important;height:26px!important;min-width:32px!important;opacity:.55}
              [data-hm-loop] .composer-human-message {background:transparent!important;border:1px solid var(--ui-stroke-secondary,#ffffff22)!important;border-radius:999px!important;margin-right:auto!important;padding:3px 14px!important;min-height:0!important}
              [data-hm-loop]:not(:has([data-slot="aui_user-touch-expand"][aria-expanded="true"])) .sticky-human-clamp {height:20px!important;max-height:20px!important;-webkit-mask-image:none!important;mask-image:none!important}
              [data-hm-loop]:not(:has([data-slot="aui_user-touch-expand"][aria-expanded="true"])) .sticky-human-clamp>* {display:none!important}
              [data-hm-loop]:not(:has([data-slot="aui_user-touch-expand"][aria-expanded="true"])) .sticky-human-clamp::before {content:attr(data-hm-label);display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;font-size:12px;line-height:20px;opacity:.65}
              [data-hm-loop]:not(:has([data-slot="aui_user-touch-expand"][aria-expanded="true"])) .sticky-human-clamp {width:max-content!important;max-width:100%!important}
              [data-hm-loop] [data-slot="aui_user-touch-edit"] {display:none!important}
              [data-hm-loop] div:has(>[data-slot="aui_user-touch-expand"]) {justify-content:center!important}
            }
        """.trimIndent()

        /**
         * Marks automatic "/loop wakeup" turns so [userMessageCss] can show them as one short line.
         * Runs only inside the page: reads the text, writes two data attributes, sends nothing.
         */
        val loopTagScript="""
            (()=>{if(window.__hmLoopTag)return;window.__hmLoopTag=true;let queued=false;
            const run=()=>{queued=false;document.querySelectorAll('[data-slot="aui_user-message-root"]').forEach(root=>{
              const body=root.querySelector('[data-slot="aui_user-message-text"]'),box=root.querySelector('.sticky-human-clamp');
              const m=body&&/^\s*\[\/loop wakeup #(\d+), every ([^\]]+)\]\s*(?:Recurring task: "([^"]*)")?/.exec(body.textContent);
              if(!m||!box){if(root.hasAttribute('data-hm-loop'))root.removeAttribute('data-hm-loop');return}
              const label='↻ Döngü #'+m[1]+' · '+m[2]+(m[3]?' · '+m[3]:'');
              if(box.dataset.hmLabel!==label)box.dataset.hmLabel=label;
              if(!root.hasAttribute('data-hm-loop'))root.setAttribute('data-hm-loop','')})};
            new MutationObserver(()=>{if(!queued){queued=true;requestAnimationFrame(run)}}).observe(document.body,{childList:true,subtree:true,characterData:true});run()})()
        """.trimIndent()
        val mobileChoices get()=entries.filter{it!=SERVER}
        fun fromStored(value:String?)=mobileChoices.firstOrNull{it.name==value} ?: HERMES
    }

    fun stylesheet(compact:Boolean):String = buildString {
        if(this@HermesWebAppearance!=SERVER)append("""
            :root {
              --background-base:$background!important;--background:$background!important;
              --midground-base:$text!important;--midground:$text!important;
              --ui-base:$text!important;--ui-accent:$accent!important;--ui-accent-secondary:$accent!important;--ui-blue:$accent!important;--ui-warm:$accent!important;
              --ui-text-primary:$text!important;
              --ui-text-secondary:color-mix(in srgb,$text 78%,transparent)!important;
              --ui-text-tertiary:color-mix(in srgb,$text 67%,transparent)!important;
              --ui-chat-surface-background:$background!important;--ui-sidebar-surface-background:$surface!important;
              --ui-surface-background:$surface!important;--ui-editor-surface-background:$surface!important;
              --ui-terminal-surface-background:$background!important;--ui-widget-surface-background:$surface!important;
              --ui-bg-chrome:$surface!important;--ui-bg-sidebar:$surface!important;--ui-bg-editor:$surface!important;
              --ui-chat-bubble-background:color-mix(in srgb,$accent 12%,$surface)!important;
              --ui-chat-bubble-opaque-background:$surface!important;--composer-fill:$surface!important;
              --ui-control-hover-background:color-mix(in srgb,$accent 14%,$surface)!important;
              --ui-row-hover-background:color-mix(in srgb,$accent 8%,$surface)!important;
              --ui-row-active-background:color-mix(in srgb,$accent 16%,$surface)!important;
              --ui-stroke-primary:color-mix(in srgb,$text 20%,transparent)!important;
              --ui-stroke-secondary:color-mix(in srgb,$text 12%,transparent)!important;
              --color-foreground:$text!important;--color-primary:$accent!important;--color-primary-foreground:$background!important;
              --color-card:$surface!important;--color-card-foreground:$text!important;
              --color-popover:$surface!important;--color-popover-foreground:$text!important;
              --color-muted-foreground:color-mix(in srgb,$text 75%,transparent)!important;
              --color-border:color-mix(in srgb,$text 17%,transparent)!important;--color-ring:$accent!important;
              --theme-font-sans:system-ui,-apple-system,Roboto,sans-serif!important;
              --theme-font-display:var(--theme-font-sans)!important;--theme-base-size:15px!important;
              --theme-radius:14px!important;--radius:14px!important;
              color-scheme:dark;
            }
            body {background:$background!important;color:$text!important}
            [data-slot="aui_intro"] .wordmark {font-family:system-ui,sans-serif!important;font-weight:750!important;letter-spacing:-.05em!important;mix-blend-mode:normal!important;color:$text!important}
        """.trimIndent())
        append(userMessageCss)
        append("""
            @media(max-width:768px) {
              :root {--titlebar-control-size:44px!important;--titlebar-control-height:44px!important;--titlebar-icon-size:20px!important;--composer-control-size:44px!important;--composer-control-primary-size:44px!important}
              .titlebar-icon-button {min-width:44px!important;min-height:44px!important;border-radius:12px!important}
              [data-slot="compact-tab-picker"] {min-height:48px}
              [data-slot="aui_intro"] .wordmark {font-size:clamp(24px,7vw,30px)!important;line-height:1.15!important}
              [data-slot="aui_intro"] p {max-width:30rem;margin-inline:auto;padding-inline:16px}
              [data-slot="composer-root"] {border-radius:20px!important}
              [data-slot="composer-rich-input"] {font-size:16px!important;line-height:1.5!important}
              [data-slot="sidebar"] {max-width:92vw}
              [data-slot="statusbar"] {overflow-x:auto;scrollbar-width:none}
              [data-slot="dialog-content"],[data-slot="sheet-content"] {max-width:calc(100vw - 16px)}
            }
            @media(prefers-reduced-motion:reduce) {html {scroll-behavior:auto!important}}
        """.trimIndent())
        if(compact)append("""
            @media(max-width:768px) {
              [data-slot="statusbar"],[data-titlebar-cluster] {display:none!important}
              div[style*="height:"]:has(>div>div>[data-slot="compact-tab-picker"]) {height:0!important;min-height:0!important;overflow:hidden!important;padding:0!important;margin:0!important}
              [data-slot="compact-tab-picker"] {display:none!important}
            }
        """.trimIndent())
    }
}
