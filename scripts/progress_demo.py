"""用 tqdm 显示一个持续两分钟的进度条。

用法：
    python scripts/progress_demo.py            # 跑满 120 秒
    python scripts/progress_demo.py --seconds 10
    python scripts/progress_demo.py --task "下载模型"

需要先安装 tqdm：python -m pip install tqdm。按 Ctrl+C 可以随时中断。
"""

import argparse
import time

from tqdm import tqdm


def parse_args():
    parser = argparse.ArgumentParser(description="显示一个指定时长的 tqdm 进度条")
    parser.add_argument(
        "--seconds",
        type=float,
        default=120.0,
        help="进度总时长（秒），默认 120",
    )
    parser.add_argument(
        "--task",
        default="处理中",
        help="进度条左侧显示的任务名，默认“处理中”",
    )
    return parser.parse_args()


def main():
    args = parse_args()
    if args.seconds <= 0:
        raise SystemExit("--seconds 必须大于 0")
    total_steps = max(1, int(args.seconds))
    start = time.monotonic()
    try:
        with tqdm(
            total=total_steps,
            desc=args.task,
            bar_format="{l_bar}{bar}| {n_fmt}/{total_fmt} 秒 [{elapsed}<{remaining}]",
            smoothing=0,
        ) as bar:
            # 以单调时钟为准，而不是靠循环次数计时，系统再卡顿也不会把总时长拖长
            while True:
                elapsed = time.monotonic() - start
                if elapsed >= args.seconds:
                    break
                bar.n = min(int(elapsed), total_steps)
                bar.refresh()
                # 睡到下一整秒的边界，进度条每秒前进一格
                time.sleep(min(1.0, args.seconds - elapsed))
            # tqdm 的已用时间向下取整到秒，稍等一下再定格，结束帧才会显示完整的时长
            time.sleep(0.05)
            bar.n = total_steps
            bar.refresh()
    except KeyboardInterrupt:
        raise SystemExit(f"\n已中断：{args.task}")

    print(f"完成：{args.task}，用时 {time.monotonic() - start:.2f} 秒")


if __name__ == "__main__":
    main()
