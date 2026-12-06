export default function BrandMark({ size = 22 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <rect x="1.5" y="1.5" width="21" height="21" rx="4" stroke="#B7C7B0" strokeWidth="1.5" />
      <rect x="5" y="7" width="8" height="3" rx="1" fill="#5E9A94" />
      <rect x="9" y="12" width="10" height="3" rx="1" fill="#B7C7B0" />
      <rect x="5" y="17" width="5" height="2" rx="1" fill="#6E7681" />
    </svg>
  );
}
