[ "$BOOTMODE" = true ] || abort 'Install in the manager only'
[ "$(getprop ro.product.device)" = sheng ] || [ "$(getprop ro.product.product.device)" = sheng ] || abort 'Only for sheng'
(cd "$MODPATH" && sha256sum -c SHA256SUMS) || abort 'Invalid helper'
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/penread" 0 0 0700
ui_print 'Reboot and run Pen Trace 2.0. No automatic capture.'
