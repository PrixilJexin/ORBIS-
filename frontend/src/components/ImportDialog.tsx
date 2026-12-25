import { useState } from 'react'
import { useQueryClient, type QueryKey } from '@tanstack/react-query'
import { download, errorMessage, upload } from '../lib/api'
import { Alert, Button, Modal, Table, Td } from './ui'

interface RowError { row: number; field: string | null; message: string }
interface Report { dryRun: boolean; rows: number; imported: number; errors: RowError[] }

/**
 * Two steps: the file is first checked on the server (nothing is written), and only a clean file can be imported.
 * The import itself is all-or-nothing, so a failure never leaves half a file behind.
 */
export function ImportDialog({ what, path, template, invalidate, onClose }: { what: string; path: string; template: string; invalidate: QueryKey; onClose: () => void }) {
  const qc = useQueryClient()
  const [file, setFile] = useState<File | null>(null)
  const [report, setReport] = useState<Report | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function run(dryRun: boolean) {
    if (!file) return
    setBusy(true)
    setError(null)
    try {
      const form = new FormData()
      form.append('file', file)
      const r = await upload<Report>(`${path}?dryRun=${dryRun}`, form)
      setReport(r)
      if (!dryRun && r.imported > 0) await qc.invalidateQueries({ queryKey: invalidate })
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy(false)
    }
  }

  const checkedClean = report?.dryRun && report.errors.length === 0 && report.rows > 0
  const done = report && !report.dryRun && report.imported > 0
  return (
    <Modal open wide title={`Import ${what} from CSV`} onClose={onClose}>
      <div className="space-y-3">
        <p className="text-sm text-slate-600">
          Use a UTF-8 CSV file with one {what.replace(/s$/, '')} per row (comma or semicolon separated, up to 5,000 rows).{' '}
          <button type="button" className="text-indigo-700 hover:underline" onClick={() => download(template, `${what}-template.csv`).catch((e) => setError(errorMessage(e)))}>Download the template</button> for the column names.
        </p>
        {!done && (
          <input
            type="file"
            accept=".csv,text/csv"
            aria-label="CSV file"
            className="block w-full text-sm"
            onChange={(e) => { setFile(e.target.files?.[0] ?? null); setReport(null); setError(null) }}
          />
        )}
        {error && <Alert>{error}</Alert>}
        {report && report.errors.length > 0 && (
          <>
            <Alert>{report.errors.length} problem{report.errors.length === 1 ? '' : 's'} found. Nothing was imported; fix the file and check it again.</Alert>
            <div className="max-h-72 overflow-auto">
              <Table head={['Row', 'Column', 'Problem']}>
                {report.errors.slice(0, 200).map((e, i) => (
                  <tr key={i}><Td>{e.row || '–'}</Td><Td>{e.field ?? '–'}</Td><Td>{e.message}</Td></tr>
                ))}
              </Table>
            </div>
          </>
        )}
        {checkedClean && <Alert tone="success">All {report.rows} rows are valid. Nothing has been imported yet.</Alert>}
        {report && report.rows === 0 && report.errors.length === 0 && <Alert tone="warning">The file has a header but no rows.</Alert>}
        {done && <Alert tone="success">Imported {report.imported} {what}.</Alert>}
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>{done ? 'Done' : 'Cancel'}</Button>
          {!done && (checkedClean
            ? <Button disabled={busy} onClick={() => run(false)}>{busy ? 'Importing…' : `Import ${report.rows} ${what}`}</Button>
            : <Button disabled={!file || busy} onClick={() => run(true)}>{busy ? 'Checking…' : 'Check file'}</Button>)}
        </div>
      </div>
    </Modal>
  )
}
