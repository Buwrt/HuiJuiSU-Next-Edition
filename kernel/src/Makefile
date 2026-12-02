# Build against the exact prepared target tree; never override its ABI flags.
obj-m += hui_all.o
hui_all-y := hui_main.o
# Explicit opt-in. The default remains the verified protocol-1 control module.
ifeq ($(HUI_ROOT_DEVELOPMENT),1)
hui_all-y += hui_root.o
ccflags-y += -DHUI_ROOT_DEVELOPMENT=1
endif
ccflags-y += -Wall -Wno-unused-parameter
