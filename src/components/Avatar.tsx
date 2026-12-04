import React from 'react';
import { avatarColorFor, initialFor } from '../utils/avatar';

interface AvatarProps {
  name: string;
  size?: number;
  photoUrl?: string;
  customAvatarUrl?: string;
  avatarSource?: 'google' | 'custom' | 'default';
  backgroundColor?: string;
  className?: string;
}

export function Avatar({
  name,
  size = 40,
  photoUrl,
  customAvatarUrl,
  avatarSource,
  backgroundColor,
  className = '',
}: AvatarProps) {
  const [failedUrl, setFailedUrl] = React.useState<string | null>(null);

  const resolvedUrl =
    avatarSource === 'default'
      ? undefined
      : avatarSource === 'custom'
        ? customAvatarUrl
        : customAvatarUrl || photoUrl;

  const imgFailed = Boolean(resolvedUrl && failedUrl === resolvedUrl);
  const bg = backgroundColor ?? avatarColorFor(name);
  const fontSize = Math.max(11, Math.round(size * 0.4));

  return (
    <div
      style={{ width: size, height: size, backgroundColor: resolvedUrl && !imgFailed ? undefined : bg }}
      className={`relative shrink-0 overflow-hidden rounded-full flex items-center justify-center select-none font-bold text-white ${className}`}
    >
      {resolvedUrl && !imgFailed ? (
        <img
          src={resolvedUrl}
          alt={name}
          onError={() => setFailedUrl(resolvedUrl)}
          className="h-full w-full object-cover"
        />
      ) : (
        <span style={{ fontSize }} aria-hidden="true">
          {initialFor(name)}
        </span>
      )}
    </div>
  );
}
