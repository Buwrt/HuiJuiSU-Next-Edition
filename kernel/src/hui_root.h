/* SPDX-License-Identifier: GPL-2.0-only */
#ifndef HUI_ROOT_INTERNAL_H
#define HUI_ROOT_INTERNAL_H
#ifdef HUI_ROOT_DEVELOPMENT
int hui_root_init(void);
void hui_root_exit(void);
#else
static inline int hui_root_init(void) { return 0; }
static inline void hui_root_exit(void) { }
#endif
#endif
