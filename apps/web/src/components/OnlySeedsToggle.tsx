import { Link } from 'react-router-dom';

/** Narrows a plant picker to the plants the person has seeds for. */
export default function OnlySeedsToggle({ checked, onChange, empty }: {
  checked: boolean;
  onChange: (checked: boolean) => void;
  /** Nothing to show, and not because of a search. */
  empty: boolean;
}) {
  return (
    <div style={{ fontSize: '0.8rem', margin: '0.3rem 0' }}>
      <label style={{ display: 'flex', alignItems: 'center', gap: '0.35rem', cursor: 'pointer' }}>
        <input type="checkbox" checked={checked} onChange={e => onChange(e.target.checked)} />
        Only seeds I have
      </label>
      {checked && (
        <p style={{ margin: '0.15rem 0 0', fontSize: '0.75rem' }}>
          {empty ? 'None yet. Add them in ' : 'Seeds linked to the plant library in '}
          <Link to="/seeds">My seeds</Link>.
        </p>
      )}
    </div>
  );
}
