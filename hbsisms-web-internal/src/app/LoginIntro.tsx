import { useLayoutEffect, useRef } from 'react';
import { Fish } from 'lucide-react';

const FLY = { delay: 480, duration: 520, easing: 'cubic-bezier(0.65, 0, 0.2, 1)', fill: 'forwards' as const };

/** Phần nền xanh còn lại khi mép chéo đã quét được `s` (0 = kín màn hình, 2 = qua hết góc dưới phải). */
const wipe = (s: number) => {
  const x = (n: number) => `${(s + n) * 100}%`;
  return `polygon(${x(1)} -100%, ${x(5)} -100%, ${x(2)} 200%, ${x(-2)} 200%)`;
};

/**
 * Màn chào ngay sau đăng nhập: logo hiện giữa nền xanh, bay về đúng chỗ của nó trên thanh bên
 * (nền vẫn xanh kín), rồi nền xanh được quét đi từ góc trên trái xuống hết màn hình.
 */
export function LoginIntro({ onDone }: { onDone: () => void }) {
  const curtainRef = useRef<HTMLDivElement>(null);
  const logoRef = useRef<HTMLSpanElement>(null);

  useLayoutEffect(() => {
    const curtain = curtainRef.current;
    const logo = logoRef.current;
    if (!curtain || !logo || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      onDone();
      return undefined;
    }

    const animations = [
      logo.animate(
        [
          { opacity: 0, transform: 'translateY(28px) scale(0.7)' },
          { opacity: 1, transform: 'translateY(-8px) scale(1.04)', offset: 0.65 },
          { opacity: 1, transform: 'none' },
        ],
        { duration: 380, easing: 'ease-out', fill: 'backwards' },
      ),
    ];

    const to = document.querySelector('[data-brand-icon]')?.getBoundingClientRect();
    let wipeDelay = FLY.delay + FLY.duration;
    if (to && to.width > 0) {
      // offset* không bị ảnh hưởng bởi transform của hiệu ứng đang chạy.
      const dx = to.left + to.width / 2 - (logo.offsetLeft + logo.offsetWidth / 2);
      const dy = to.top + to.height / 2 - (logo.offsetTop + logo.offsetHeight / 2);
      animations.push(
        logo.animate(
          [{ transform: 'none' }, { transform: `translate(${dx}px, ${dy}px) scale(${to.width / logo.offsetWidth})` }],
          FLY,
        ),
      );
    } else {
      // Điện thoại: thanh bên đang ẩn, không có chỗ để bay về nên logo mờ dần tại chỗ.
      animations.push(
        logo.animate([{ opacity: 1 }, { opacity: 0 }], { delay: 560, duration: 240, easing: 'ease-out', fill: 'forwards' }),
      );
      wipeDelay = 760;
    }
    const last = curtain.animate([{ clipPath: wipe(0) }, { clipPath: wipe(2) }], {
      delay: wipeDelay,
      duration: 700,
      easing: 'cubic-bezier(0.5, 0, 0.3, 1)',
      fill: 'forwards',
    });
    last.onfinish = onDone;
    animations.push(last);

    return () => animations.forEach((animation) => animation.cancel());
  }, [onDone]);

  return (
    <div aria-hidden className="fixed inset-0 z-[100] overflow-hidden">
      <div ref={curtainRef} className="absolute inset-0 bg-sidebar" />
      <span
        ref={logoRef}
        className="absolute left-[calc(50%-48px)] top-[calc(50%-48px)] flex h-24 w-24 items-center justify-center rounded-[36px] bg-primary text-white"
      >
        <Fish size={48} />
      </span>
    </div>
  );
}
