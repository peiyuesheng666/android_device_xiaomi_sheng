[ "$BOOTMODE" = true ] || abort 'Install in the manager only'
. "$MODPATH/guard.sh"
compatible || abort 'Not supported: check sheng R2, kernel and original THP files'
(cd "$MODPATH" && sha256sum -c SHA256SUMS) || abort 'Damaged package'
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/action.sh" 0 0 0755
ui_print 'Reboot, connect M80p only, then tap Action. No automatic changes.'
