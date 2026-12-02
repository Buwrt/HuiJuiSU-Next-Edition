#!/system/bin/sh
# Kept for old callers. Activation now uses the manager's verified HUI loader.
# Never stop another root provider or infer success from a daemon marker file.
echo "旧热接管脚本已停用。请打开管理器 → HUI 模式 → 加载 HUI LKM。" >&2
exit 2
