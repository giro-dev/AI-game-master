/**
 * AI Game Master — Shared panel utilities and PanelContext interface.
 *
 * Utilities that are used by more than one subpanel live here so that
 * there is a single, testable implementation.
 */

/**
 * Minimal interface that every subpanel receives so it can trigger
 * re-renders and access the host Application's DOM element without
 * depending on the concrete Application class.
 */
export interface PanelContext {
    /** The jQuery/HTMLElement of the rendered Application window. */
    readonly element: any;
    /** Request a re-render of the host Application. */
    render(force?: boolean): void;
    /** Returns the last adventure roll captured by the FeaturesPanel. */
    getLastRoll(): any;
    /** Returns the actor type currently selected in the GeneratePanel. */
    getSelectedActorType(): string;
    /** Returns the active adventure session ID (null when no session is running). */
    getAdventureSessionId(): string | null;
}

/* ── Subtabs ────────────────────────────────────────────────────────── */

/**
 * Wire the `.ai-gm-subtabs` navigation of a panel. Visibility is driven only by
 * the `active` class: the stylesheet uses `!important`, so jQuery show/hide
 * (inline styles) cannot override it.
 */
export function wireSubtabs(html: any): void {
    const buttons = html.find('.ai-gm-subtabs [data-subtab]');
    const contents = html.find('.ai-gm-subtab-content');

    const activate = (subtab: string): void => {
        buttons.removeClass('active').filter(`[data-subtab="${subtab}"]`).addClass('active');
        contents.removeClass('active').filter(`[data-subtab-content="${subtab}"]`).addClass('active');
    };

    buttons.off('click.subtabs').on('click.subtabs', (ev: any) => {
        ev.preventDefault();
        const subtab = String(ev.currentTarget?.dataset?.subtab ?? '');
        if (subtab) activate(subtab);
    });

    const current = buttons.filter('.active').first();
    const initial = (current.length ? current : buttons.first()).data('subtab');
    if (initial) activate(String(initial));
}

/* ── Progress bar helpers ───────────────────────────────────────────── */

export function showProgress(html: any, prefix: string, message: string, percent: number): void {
    const container = html.find(`#${prefix}-progress`);
    container.addClass('active');
    container.find(`#${prefix}-progress-text`).text(message);
    container.find(`#${prefix}-progress-bar`).css('width', `${percent}%`);
}

export function hideProgress(html: any, prefix: string): void {
    html.find(`#${prefix}-progress`).removeClass('active');
}

/* ── String helpers ─────────────────────────────────────────────────── */

export function escapeHtml(text: string): string {
    return String(text)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#039;');
}

export function stripHtml(html: string): string {
    if (!html) return '';
    const tmp = document.createElement('DIV');
    tmp.innerHTML = html;
    return tmp.textContent || tmp.innerText || '';
}
