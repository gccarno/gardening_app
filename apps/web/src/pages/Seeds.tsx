import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiFetch } from '@garden/shared';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useGardens } from '../hooks/useGardens';
import { plantImageUrl } from '../utils/images';

interface Seed {
  id: number;
  name: string;
  library_id: number | null;
  variety: string | null;
  amount: Amount;
  packet_year: number | null;
  notes: string | null;
  sow_indoor_weeks: number | null;
  direct_sow_offset: number | null;
  photo: string | null;
  image_filename: string | null;
  sowing: { date: string; where: 'indoors' | 'outdoors' } | null;
}

type Amount = 'plenty' | 'some' | 'low';
const AMOUNTS: Record<Amount, string> = { plenty: 'Plenty left', some: 'Some left', low: 'Nearly out' };

interface SeedForm {
  id: number | null;
  name: string;
  library_id: number | null;
  variety: string;
  amount: Amount;
  packet_year: string;
  notes: string;
  indoors: string;
  outdoors: string;
  outdoorsSide: 'before' | 'after';
  photo: string | null;
  removePhoto: boolean;
  file: File | null;
}

const EMPTY: SeedForm = {
  id: null, name: '', library_id: null, variety: '', amount: 'plenty', packet_year: '', notes: '',
  indoors: '', outdoors: '', outdoorsSide: 'after', photo: null, removePhoto: false, file: null,
};

const isoDay = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

const formatDay = (iso: string) =>
  new Date(iso + 'T00:00:00').toLocaleDateString('en-US', { month: 'short', day: 'numeric' });

async function send(path: string, method: string, body?: object | FormData) {
  const isForm = body instanceof FormData;
  const res = await apiFetch(path, {
    method,
    headers: body && !isForm ? { 'Content-Type': 'application/json' } : undefined,
    body: isForm ? body : body && JSON.stringify(body),
  });
  const data = await res.json().catch(() => null);
  if (!res.ok) throw new Error(typeof data?.detail === 'string' ? data.detail : 'Something went wrong. Try again.');
  return data;
}

const errorText = (e: unknown) => (e instanceof Error ? e.message : 'Something went wrong. Try again.');

function toForm(s: Seed): SeedForm {
  return {
    ...EMPTY, id: s.id, name: s.name, library_id: s.library_id, variety: s.variety ?? '', amount: s.amount,
    packet_year: s.packet_year?.toString() ?? '', notes: s.notes ?? '',
    indoors: s.sow_indoor_weeks?.toString() ?? '',
    outdoors: s.direct_sow_offset != null ? String(Math.abs(s.direct_sow_offset)) : '',
    outdoorsSide: (s.direct_sow_offset ?? 0) < 0 ? 'before' : 'after',
    photo: s.photo,
  };
}

function toBody(f: SeedForm) {
  const num = (v: string) => (v === '' ? null : Number(v));
  const outdoors = num(f.outdoors);
  return {
    name: f.name.trim(), library_id: f.library_id, variety: f.variety || null, amount: f.amount,
    packet_year: num(f.packet_year), notes: f.notes || null,
    sow_indoor_weeks: num(f.indoors),
    direct_sow_offset: outdoors && f.outdoorsSide === 'before' ? -outdoors : outdoors,
  };
}

/** Typing a name offers plants from the library; picking one brings its sowing dates. */
function PlantNameInput({ form, onChange }: { form: SeedForm; onChange: (f: Partial<SeedForm>) => void }) {
  const [query, setQuery] = useState('');
  useEffect(() => {
    const t = setTimeout(() => setQuery(form.library_id ? '' : form.name.trim()), 250);
    return () => clearTimeout(t);
  }, [form.name, form.library_id]);
  const { data } = useQuery<{ entries: { id: number; name: string; type?: string }[] }>({
    queryKey: ['library', 'match', query],
    queryFn: () => send(`/api/library?q=${encodeURIComponent(query)}&best_match=true&per_page=6`, 'GET'),
    enabled: query.length >= 2,
  });
  const matches = query && !form.library_id ? data?.entries ?? [] : [];

  return (
    <div>
      <label>
        Plant *
        <input className="form-input" value={form.name} maxLength={100} autoFocus={!form.id} autoComplete="off"
               placeholder="Start typing, e.g. tomato"
               onChange={e => onChange({ name: e.target.value, library_id: null })} />
      </label>
      {matches.length > 0 && (
        <ul className="seed-matches">
          {matches.map(m => (
            <li key={m.id}>
              <button type="button" onClick={() => onChange({ name: m.name, library_id: m.id })}>
                {m.name}{m.type && <span className="muted">{m.type}</span>}
              </button>
            </li>
          ))}
        </ul>
      )}
      <p className="seed-hint">
        {form.library_id
          ? '✓ Linked to the plant library'
          : 'Pick a match to get its sowing dates, or keep your own name.'}
      </p>
    </div>
  );
}

function SeedEditor({ initial, hasDates, onClose, onSaved }: {
  initial: SeedForm; hasDates: boolean; onClose: () => void; onSaved: (problem?: string) => void;
}) {
  const [form, setForm] = useState(initial);
  const change = (f: Partial<SeedForm>) => setForm(prev => ({ ...prev, ...f }));
  const fileRef = useRef<HTMLInputElement>(null);
  const [preview, setPreview] = useState<string | null>(null);
  useEffect(() => {
    if (!form.file) { setPreview(null); return; }
    const url = URL.createObjectURL(form.file);
    setPreview(url);
    return () => URL.revokeObjectURL(url);
  }, [form.file]);

  const save = useMutation({
    mutationFn: async () => {
      const seed: Seed = form.id
        ? await send(`/api/seeds/${form.id}`, 'PUT', toBody(form))
        : await send('/api/seeds', 'POST', toBody(form));
      // The seed is saved by now, so a photo that fails must not look like nothing was.
      try {
        if (form.file) {
          const data = new FormData();
          data.append('image', form.file);
          await send(`/api/seeds/${seed.id}/photo`, 'POST', data);
        } else if (form.removePhoto) {
          await send(`/api/seeds/${seed.id}/photo`, 'DELETE');
        }
      } catch (e) {
        return `${seed.name} was saved, but not the change to its photo: ${errorText(e)}`;
      }
    },
    onSuccess: problem => onSaved(problem),
  });

  const picture = preview ?? (form.removePhoto ? null : plantImageUrl(form.photo));

  return (
    <div className="modal-overlay">
      <form className="modal-box seed-editor" role="dialog" aria-label={form.id ? 'Edit seeds' : 'Add seeds'}
            onSubmit={e => { e.preventDefault(); save.mutate(); }}>
        <h3>{form.id ? 'Edit seeds' : 'Add seeds'}</h3>
        <PlantNameInput form={form} onChange={change} />
        <label>
          Variety
          <input className="form-input" value={form.variety} maxLength={100} placeholder="e.g. Roma"
                 onChange={e => change({ variety: e.target.value })} />
        </label>
        <div className="seed-editor__row">
          <label>
            How much is left
            <select className="form-input" value={form.amount} onChange={e => change({ amount: e.target.value as Amount })}>
              {Object.entries(AMOUNTS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
            </select>
          </label>
          <label>
            Year on the packet
            <input className="form-input" type="number" min={1950} max={2100} value={form.packet_year}
                   onChange={e => change({ packet_year: e.target.value })} />
          </label>
        </div>

        <div>
          <span>Photo</span>
          <div className="seed-editor__photo">
            {picture && <img src={picture} alt="Seed packet" />}
            <button type="button" className="btn btn--ghost btn--sm" onClick={() => fileRef.current?.click()}>
              {picture ? 'Change photo' : 'Add a photo'}
            </button>
            {picture && (
              <button type="button" className="btn btn--ghost btn--sm"
                      onClick={() => change({ file: null, removePhoto: true })}>Remove</button>
            )}
            <input ref={fileRef} type="file" accept="image/*" hidden aria-label="Packet photo"
                   onChange={e => {
                     const file = e.target.files?.[0];
                     if (file) change({ file, removePhoto: false });
                     e.target.value = '';
                   }} />
          </div>
        </div>

        <label>
          Notes
          <textarea className="form-input" rows={2} value={form.notes} onChange={e => change({ notes: e.target.value })} />
        </label>

        <details open={!hasDates || !!form.indoors || !!form.outdoors}>
          <summary>Sowing dates from the packet</summary>
          <p className="seed-hint">Leave these empty to use the plant library's dates.</p>
          <div className="seed-editor__weeks">
            <span>Indoors</span>
            <input className="form-input" type="number" min={0} max={26} value={form.indoors}
                   aria-label="Weeks before the last frost to sow indoors"
                   onChange={e => change({ indoors: e.target.value })} />
            <span>weeks before the last frost</span>
          </div>
          <div className="seed-editor__weeks">
            <span>Outdoors</span>
            <input className="form-input" type="number" min={0} max={26} value={form.outdoors}
                   aria-label="Weeks from the last frost to sow outdoors"
                   onChange={e => change({ outdoors: e.target.value })} />
            <span>weeks</span>
            <select className="form-input" value={form.outdoorsSide} aria-label="Before or after the last frost"
                    onChange={e => change({ outdoorsSide: e.target.value as 'before' | 'after' })}>
              <option value="before">before</option>
              <option value="after">after</option>
            </select>
            <span>the last frost</span>
          </div>
        </details>

        {save.isError && <p className="form-error" role="alert">{errorText(save.error)}</p>}
        <div className="seed-editor__buttons">
          <button className="btn" disabled={!form.name.trim() || save.isPending}>
            {save.isPending ? 'Saving…' : 'Save'}
          </button>
          <button type="button" className="btn btn--ghost" onClick={onClose}>Cancel</button>
        </div>
      </form>
    </div>
  );
}

export default function Seeds() {
  const qc = useQueryClient();
  const { data: gardens } = useGardens();
  const [pickedGarden, setPickedGarden] = useState<number | null>(null);
  const storedGarden = Number(localStorage.getItem('defaultGardenId'));
  const garden = gardens?.find(g => g.id === pickedGarden)
    ?? gardens?.find(g => g.id === storedGarden) ?? gardens?.[0];

  const { data, isLoading, isError } = useQuery<{ has_frost_date: boolean; seeds: Seed[] }>({
    queryKey: ['seeds', garden?.id],
    queryFn: () => send(`/api/seeds${garden ? `?garden_id=${garden.id}` : ''}`, 'GET'),
    enabled: !!gardens,
    placeholderData: prev => prev,
  });

  const [editing, setEditing] = useState<{ form: SeedForm; hasDates: boolean } | null>(null);
  const [message, setMessage] = useState<{ text: string; tasks?: boolean } | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['seeds'] });

  const add = useMutation({
    mutationFn: (s: Seed) => send(`/api/seeds/${s.id}/add-to-garden`, 'POST', { garden_id: garden!.id }),
    onSuccess: (r: { plant_name: string; due_date: string | null }) => {
      setMessage({
        text: `${r.plant_name} added to ${garden?.name}, with a sowing task${r.due_date ? ` for ${formatDay(r.due_date)}` : ''}.`,
        tasks: true,
      });
      for (const key of ['plants', 'tasks', 'dashboard']) qc.invalidateQueries({ queryKey: [key] });
    },
    onError: e => setMessage({ text: errorText(e) }),
  });
  const remove = useMutation({
    mutationFn: (s: Seed) => send(`/api/seeds/${s.id}`, 'DELETE'),
    onSuccess: refresh,
    onError: e => setMessage({ text: errorText(e) }),
  });

  if (isLoading || !gardens) return <p className="muted">Loading…</p>;
  if (isError || !data) return <p className="form-error">Your seeds couldn't be loaded.</p>;

  const today = isoDay(new Date());
  const dated = data.seeds.filter(s => s.sowing).sort((a, b) => a.sowing!.date.localeCompare(b.sowing!.date));
  const groups = [
    { title: 'Sow now', seeds: dated.filter(s => s.sowing!.date <= today) },
    { title: 'Coming up', seeds: dated.filter(s => s.sowing!.date > today) },
    { title: data.has_frost_date ? 'No sowing dates yet' : 'Your seeds', seeds: data.seeds.filter(s => !s.sowing) },
  ].filter(g => g.seeds.length > 0);

  return (
    <>
      <div className="seeds-header">
        <h1>My seeds</h1>
        {gardens.length > 1 && (
          <select className="form-input" aria-label="Garden" value={garden?.id}
                  onChange={e => setPickedGarden(Number(e.target.value))}>
            {gardens.map(g => <option key={g.id} value={g.id}>{g.name}</option>)}
          </select>
        )}
        <button className="btn" onClick={() => setEditing({ form: EMPTY, hasDates: true })}>+ Add seeds</button>
      </div>

      {message && (
        <p className="seeds-message" role="status">
          {message.text} {message.tasks && <Link to="/tasks">See tasks</Link>}
        </p>
      )}
      {data.seeds.length === 0 && (
        <p className="muted">Add the seed packets you have, and see when to sow each one.</p>
      )}
      {data.seeds.length > 0 && !data.has_frost_date && (
        <p className="seeds-message">
          {garden
            ? <>Sowing dates need {garden.name}'s last frost date. <Link to={`/gardens/${garden.id}`}>Add it here</Link></>
            : <>Sowing dates need a garden. <Link to="/gardens">Add one here</Link></>}
        </p>
      )}

      {groups.map(g => (
        <section key={g.title}>
          <h2>{g.title}</h2>
          {g.title === 'No sowing dates yet' && (
            <p className="seed-hint">Edit one to pick its plant from the library, or to add the dates on its packet.</p>
          )}
          <ul className="card-list">
            {g.seeds.map(s => (
              <li key={s.id} className="card seed-row">
                {s.image_filename
                  ? <img src={plantImageUrl(s.image_filename)!} alt="" loading="lazy" />
                  : <span className="seed-row__blank" aria-hidden>🌱</span>}
                <div className="seed-row__text">
                  <strong>{s.name}{s.variety && ` (${s.variety})`}</strong>
                  {s.sowing && (
                    <div>{s.sowing.date <= today
                      ? `Sow ${s.sowing.where} now (from ${formatDay(s.sowing.date)})`
                      : `Sow ${s.sowing.where} from ${formatDay(s.sowing.date)}`}</div>
                  )}
                  <div className="seed-hint">
                    {[AMOUNTS[s.amount], s.packet_year && `packed for ${s.packet_year}`, s.notes].filter(Boolean).join(' · ')}
                  </div>
                </div>
                <div className="seed-row__buttons">
                  {garden && (
                    <button className="btn btn--sm" disabled={add.isPending} onClick={() => add.mutate(s)}>Add to garden</button>
                  )}
                  <button className="btn btn--ghost btn--sm" aria-label={`Edit ${s.name}`}
                          onClick={() => setEditing({ form: toForm(s), hasDates: !!s.sowing || !data.has_frost_date })}>Edit</button>
                  <button className="btn btn--ghost btn--sm" aria-label={`Delete ${s.name}`}
                          onClick={() => { if (confirm(`Delete ${s.name} from your seeds?`)) remove.mutate(s); }}>Delete</button>
                </div>
              </li>
            ))}
          </ul>
        </section>
      ))}

      {editing && (
        <SeedEditor initial={editing.form} hasDates={editing.hasDates} onClose={() => setEditing(null)}
                    onSaved={problem => { setEditing(null); setMessage(problem ? { text: problem } : null); refresh(); }} />
      )}
    </>
  );
}
