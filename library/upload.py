"""Lädt out/ per FTPS nach <FTP_DIR>/bibliothek/ hoch; vorhandene gleich große Dateien werden übersprungen."""
import ftplib, os, pathlib

ftp = ftplib.FTP_TLS(os.environ['FTP_HOST'], timeout=120)
ftp.login(os.environ['FTP_USER'], os.environ['FTP_PASSWORD'])
ftp.prot_p()
ftp.encoding = 'utf-8'
ftp.cwd(os.environ.get('FTP_DIR') or '.')


def cd(name):
    try: ftp.cwd(name)
    except ftplib.error_perm: ftp.mkd(name); ftp.cwd(name)


cd('bibliothek')
root = ftp.pwd()
n = skipped = 0
for d in sorted(p for p in pathlib.Path('out').iterdir()):
    ftp.cwd(root)
    if d.is_file():  # QUELLEN.txt
        with d.open('rb') as f: ftp.storbinary(f'STOR {d.name}', f)
        continue
    cd(d.name)
    for f in sorted(d.iterdir()):
        try:
            if ftp.size(f.name) == f.stat().st_size: skipped += 1; continue
        except ftplib.error_perm:
            pass
        with f.open('rb') as fh: ftp.storbinary(f'STOR {f.name}', fh)
        n += 1
ftp.quit()
print(f'hochgeladen: {n}, schon vorhanden: {skipped}')
