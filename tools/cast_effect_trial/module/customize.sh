[ "$BOOTMODE" = true ] || abort 'Install in manager only'
[ "$(getprop ro.product.product.device)" = sheng ] && [ "$(getprop ro.product.product.name)" = custom_sheng ] || abort 'sheng PixelOS R2 only'
(cd "$MODPATH" && sha256sum -c payload.sha256 && sha256sum -c stock.sha256) || abort 'Check R2 files or disable conflicting overlays and reboot'
set_perm_recursive "$MODPATH" 0 0 0755 0644
for script in action.sh post-fs-data.sh; do set_perm "$MODPATH/$script" 0 0 0755; done
ui_print 'Reboot, then use Action to verify all three files.'
