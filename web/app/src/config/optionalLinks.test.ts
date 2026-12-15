import { describe, expect, it } from 'vitest';
import { defaults, validateData } from './protocol';

describe('optional links from the dashboard', () => {
  it('keeps a link that is set and on its own site, and drops the rest', () => {
    const data = defaults().data;
    const links = {
      ...data.links,
      website: 'https://omnity.example.org/',
      x: 'https://x.com/darkian/omnity',
      instagram: 'https://www.instagram.com/darkian/omnity/',
      telegram: 'https://t.me.evil.example/',
      youtube: 'http://youtube.com/@omnity',
      reddit: '',
    };
    const clean = validateData(JSON.parse(JSON.stringify({ ...data, links })));
    expect(clean.links.website).toBe('https://omnity.example.org/');
    expect(clean.links.x).toBe('https://x.com/darkian/omnity');
    expect(clean.links.instagram).toBe('https://www.instagram.com/darkian/omnity/');
    expect(clean.links.telegram).toBeUndefined();
    expect(clean.links.youtube).toBeUndefined();
    expect(clean.links.reddit).toBeUndefined();
  });

  it('reads a configuration from before these links', () => {
    const clean = validateData(JSON.parse(JSON.stringify(defaults().data)));
    expect(clean.links.github).toBe('https://github.com/justshivv/Opentune');
    expect(clean.links.website).toBeUndefined();
  });
});
