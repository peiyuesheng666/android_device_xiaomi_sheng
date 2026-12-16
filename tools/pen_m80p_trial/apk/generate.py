from pathlib import Path
import sys
mod=Path('../module'); trial=(mod/'trial.sh').read_text()
s=(mod/'guard.sh').read_text()+trial[trial.index('state(){'):trial.index('watch=; mine=;')]+Path('entry.sh').read_text()+trial[trial.index('watch=; mine=;'):]
s=s.replace('rmdir "$lock"','rm -f status status.tmp reads.log; cd / && rmdir "$work"').replace('V3 ','').replace('管理器后台','本应用后台').replace('采集应用','笔记应用')
Path(sys.argv[1]).write_text(s)
