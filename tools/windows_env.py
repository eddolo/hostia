"""Keep the builder's Windows profile out of compiler-generated paths."""
from pathlib import Path
import os
def configure():
    flags = os.environ.get('CARGO_ENCODED_RUSTFLAGS', '')
    for path in (str(Path.home()),str(Path.home()).replace('\\','/')):
        flags += ('\x1f' if flags else '')+'--remap-path-prefix='+path+'=/builder'
    os.environ['CARGO_ENCODED_RUSTFLAGS']=flags
    os.environ['CARGO_PROFILE_DEV_DEBUG']='0'
    os.environ['CARGO_PROFILE_DEV_INCREMENTAL']='false'
    os.environ['CL']=os.environ.get('CL','')+' /pathmap:"'+str(Path.home())+'=/builder"'
