import { Link } from 'react-router-dom'
export function NotFound({ forbidden }: { forbidden?: boolean }) {
  return (
    <div className="p-10 text-center">
      <h1 className="text-xl font-semibold">{forbidden ? 'You do not have access to this page' : 'Page not found'}</h1>
      <p className="mt-2 text-sm text-slate-500">{forbidden ? 'Ask an organization owner if you need a different role.' : 'The page you are looking for does not exist.'}</p>
      <Link to="/" className="mt-4 inline-block text-sm text-indigo-700 hover:underline">Back to dashboard</Link>
    </div>
  )
}
