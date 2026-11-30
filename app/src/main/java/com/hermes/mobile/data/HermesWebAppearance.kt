package com.hermes.mobile.data

/** Local presentation only. No account, message or server-setting changes. */
internal enum class HermesWebAppearance(val label:String,val background:String,val surface:String,val text:String,val accent:String) {
    HERMES("Hermes · özgün", "#101323", "#1b2036", "#eeeefa", "#b5a5fa"),
    SIMPLE("Sade", "#171918", "#232724", "#edf2ee", "#91d5b6"),
    WARM("Sıcak", "#211c1a", "#302723", "#f5e9dd", "#e6af91"),
    NIGHT("Gece", "#090b0e", "#15191f", "#f1f3f5", "#a8c7fa"),
    SERVER("Sunucunun görünümü", "#101323", "#1b2036", "#eeeefa", "#b5a5fa");

    companion object {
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
