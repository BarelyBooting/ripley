# RIPscrip 2.0 measuring scenes

Our own small scenes for finding out how RIPterm 2.30 draws, and the scripts that read the pictures.

- `scenes_a.py`, `scenes_a2.py`, `scenes_b.py` ... `scenes_i.py` write `scenes/*.rip` (helper: `ripscene.py`).
- `px.py` reads a 640x480 capture into palette indexes; `fit.py` holds the shape models; `measure.py` checks them against the captures.
- Captures of the original program are not in the repository. Point `RIPCAPS` at the folder that holds them.
