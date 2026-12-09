import { ImageGeneration } from 'img-fx';
import { motion } from 'motion/react';
import { useEffect, useState } from 'react';
import { call } from '../bridge';

/** generate_image in the chat: the img-fx mosaic while the provider works, then the saved image. */
export function GeneratedImage({ output, done, error }: { output: string | null; done: boolean; error: boolean }) {
  const name = output?.match(/img-\d+\.png/)?.[0];
  const [src, setSrc] = useState<string | null>(null);
  useEffect(() => {
    if (!name) return;
    try { setSrc(call<string | null>('workspaceImage', { name }) ?? null); } catch { setSrc(null); }
  }, [name]);
  if (done && (error || !src)) return null;
  return (
    <div className="gen-image">
      {src ? (
        <motion.img className="gen-frame" src={src} alt="Imagem gerada" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.4 }} />
      ) : (
        <ImageGeneration preset="pixels-organic" theme="dark">
          <div className="gen-frame" />
        </ImageGeneration>
      )}
      <span className="gen-caption">{src ? `Salva em images/${name}` : 'Gerando imagem…'}</span>
    </div>
  );
}
