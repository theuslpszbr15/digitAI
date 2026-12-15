import { Icon } from './Icons';
import { motion } from 'motion/react';
import { ease } from './motion';
import { useEffect, useState } from 'react';
import { call } from '../bridge';

export function GeneratedImage({ output, done, error }: { output: string | null; done: boolean; error: boolean }) {
  const name = output?.match(/img-\d+\.png/)?.[0];
  const [src, setSrc] = useState<string | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const [fail, setFail] = useState<string | null>(null);
  useEffect(() => {
    if (!name) return;
    try { setSrc(call<string | null>('workspaceImage', { name }) ?? null); } catch { setSrc(null); }
  }, [name]);
  if (done && (error || !src)) return null;
  const save = () => {
    try { setSaved(call<string>('saveImageToGallery', { name }) ?? 'galeria'); setFail(null); }
    catch (e) { setFail(e instanceof Error ? e.message : 'Não consegui salvar'); }
  };
  return (
    <div className="gen-image">
      {src ? (
        <motion.img className="gen-frame" src={src} alt="Imagem gerada" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 0.24, ease }} />
      ) : (
        <div className="gen-frame pending" aria-hidden><Icon.image width={32} height={32} /></div>
      )}
      <div className="gen-foot">
        <span className="gen-caption">{!src ? 'Gerando imagem…' : saved ? `Salva em ${saved}` : fail ?? 'Só no Digit'}</span>
        {src && !saved && <button className="btn sm" onClick={save}>Salvar na galeria</button>}
      </div>
    </div>
  );
}
