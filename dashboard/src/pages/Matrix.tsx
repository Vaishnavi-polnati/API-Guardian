import { useQuery } from '@tanstack/react-query'
import { getMatrix } from '../api'
import { ConsumerMatrix } from '../components/ConsumerMatrix'
import { ErrorBox, Loading } from '../components/Status'
import { useProjectId } from './ProjectLayout'

export function Matrix() {
  const projectId = useProjectId()
  const q = useQuery({ queryKey: ['matrix', projectId], queryFn: () => getMatrix(projectId) })
  return (
    <section aria-labelledby="mx-h">
      <h2 id="mx-h">Consumer matrix</h2>
      {q.isPending && <Loading what="matrix" />}
      {q.isError && <ErrorBox error={q.error} />}
      {q.data && <ConsumerMatrix matrix={q.data} />}
    </section>
  )
}
