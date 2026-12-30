export function createSettingsDrawer(context, { onResetToolbarTimer, updateThemeSettingsSummary }) {
  const { els } = context;

  function setSettingsSectionExpanded(section, expanded) {
    if (!section) return;
    const isExpanded = Boolean(expanded);
    const toggle = section.querySelector('.settings-section-toggle');
    const panelId = toggle ? toggle.getAttribute('aria-controls') : '';
    const panel = panelId && typeof document !== 'undefined' ? document.getElementById(panelId) : section.querySelector('.settings-section-panel');
    section.classList.toggle('is-open', isExpanded);
    if (toggle) toggle.setAttribute('aria-expanded', isExpanded ? 'true' : 'false');
    if (panel) {
      panel.hidden = !isExpanded;
      panel.setAttribute('aria-hidden', isExpanded ? 'false' : 'true');
    }
  }

  function resetSettingsSections() {
    if (els.settingsDrawer) els.settingsDrawer.classList.add('active');
    if (els.settingsSections) {
      els.settingsSections.forEach(section => {
        setSettingsSectionExpanded(section, section.getAttribute('data-settings-section') === 'theme');
      });
    }
    updateThemeSettingsSummary();
  }

  function toggleSettingsSection(section) {
    if (!section || !els.settingsSections) return;
    els.settingsSections.forEach(item => {
      setSettingsSectionExpanded(item, item === section);
    });
    onResetToolbarTimer();
  }

  function syncSpeedChips(rate) {
    if (!els.speedChips) return;
    const numeric = parseFloat(rate);
    els.speedChips.forEach(chip => {
      const chipRate = parseFloat(chip.getAttribute('data-speed'));
      const active = Number.isFinite(numeric) && Math.abs(chipRate - numeric) < 0.05;
      chip.classList.toggle('active', active);
      chip.setAttribute('aria-pressed', active ? 'true' : 'false');
    });
  }

  return {
    resetSettingsSections,
    syncSpeedChips,
    toggleSettingsSection
  };
}
