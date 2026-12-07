// Replay the stock OS3 StreamPCM update handler and the reload part of start().
.section .text.stockpcm,"ax"
.balign 4096
image:
.macro body addr, end
.org image+\addr
.incbin "stock-pal.so", \addr, \end-\addr
.endm
.macro bind addr, func
.org image+\addr
b \func
.endm
body 0x9f320, 0x9f338 // OEM parameter jump table
body 0x2e1a60, 0x2e1b30
body 0x2e23c0, 0x2e23c8
b start_done
.global stock_set
.set stock_set,image+0x2e5f84
body 0x2e5f84, 0x2e7488
body 0x2e8b9c, 0x2e8d30
bind 0x459918, calloc
bind 0x459990, free
bind 0x459ae0, ignored // single-threaded fixture mutex
bind 0x459af8, ignored
bind 0x45a758, image+0x2e8b9c
bind 0x461e80, memcpy
.org image+0x463de0
.global stock_session_vtable
stock_session_vtable:
.space 0x38
.quad capture_packet
.org image+0x465288
.global stock_pcm_vtable
stock_pcm_vtable:
.org image+0x46a128
.quad log_mask
.org image+0x46a178
.quad manager_ptr

.text
.global stock_start_reload
stock_start_reload:
 stp x19,x20,[sp,#-64]!
 stp x22,x23,[sp,#16]
 stp x24,x25,[sp,#32]
 str x30,[sp,#48]
 mov x19,x0
 ldr x25,=manager_ptr
 b image+0x2e1a60
start_done:
 ldr x30,[sp,#48]
 ldp x24,x25,[sp,#32]
 ldp x22,x23,[sp,#16]
 ldp x19,x20,[sp],#64
 ret
.section .note.GNU-stack,"",%progbits
