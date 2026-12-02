/* SPDX-License-Identifier: GPL-2.0-or-later */
/*
 * KernelPatch 版本码，必须与 app/src/main/assets/kp/kpimg 的发布版本一致。
 * 上游 APatch 当前配套：KernelPatch 0.13.9。
 * 由 kernel/tools/fetch_kernelpatch.py 在拉取二进制时同步更新，切勿手改后
 * 忘记同步 kpimg，否则 SuperCall 会被内核以版本不符拒绝。
 */
#ifndef HUIJUI_KP_VERSION_H_
#define HUIJUI_KP_VERSION_H_

#define MAJOR 0
#define MINOR 13
#define PATCH 9

#endif /* HUIJUI_KP_VERSION_H_ */
