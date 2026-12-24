import { useState } from 'react';
import DuskCurveGraph from '../components/DuskCurveGraph.jsx';

const CURVES = [
  ['linear', 'Simple', 'The volume falls evenly.'],
  ['logarithmic', 'Advanced', 'Fast initial drop, gentle tail. Perceived as a steady even decrease.'],
];

/** How long Sleep takes to fade out, and the shape of the fade. */
export default function FadeSettings({ minutes, curve, onChange }) {
  const [showGraph, setShowGraph] = useState(false);

  return (
    <div className="config-card">
      <div className="config-row config-column">
        <label className="config-name" htmlFor="sleep-minutes">Fade Duration &mdash; {minutes} minutes</label>
        <div className="slider-wrap">
          <input
            id="sleep-minutes"
            type="range"
            min="5"
            max="90"
            value={minutes}
            onChange={e => onChange({ sleepMinutes: Number(e.target.value) })}
          />
          <div className="slider-labels">
            <span className="slider-val">5 min</span>
            <span className="slider-val">90 min</span>
          </div>
        </div>
      </div>
      <div className="config-row config-column">
        <fieldset className="plain-fieldset">
          <legend className="config-name">Fade Curve</legend>
          <div className="curve-row">
          {CURVES.map(([value, label, description]) => (
            <div className="curve-option" key={value}>
              <button
                type="button"
                className={`btn btn-small ${curve === value ? 'btn-primary' : 'btn-ghost'}`}
                aria-pressed={curve === value}
                onClick={() => onChange({ sleepCurve: value })}
              >{label}</button>
              <div className="config-value">{description}</div>
            </div>
          ))}
          </div>
        </fieldset>
        <button type="button" className="link-button" aria-expanded={showGraph} onClick={() => setShowGraph(!showGraph)}>
          About the advanced curve
        </button>
        {showGraph && <DuskCurveGraph />}
      </div>
    </div>
  );
}
