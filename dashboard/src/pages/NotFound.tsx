export function NotFound({ as: H = 'h1' }: { as?: 'h1' | 'h2' }) {
  return (
    <div role="alert">
      <H>Not found</H>
      <p>That page does not exist.</p>
    </div>
  )
}
