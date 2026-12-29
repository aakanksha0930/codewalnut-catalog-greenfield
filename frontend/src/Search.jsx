import { useEffect, useRef, useState } from 'react';
import { hideProduct, searchProducts } from './api.js';

const PAGE_SIZE = 20;
const MAX_PAGE = 1000; // API limit, zero-based
const DEBOUNCE_MS = 300;
const CATEGORIES = [['TOOLS', 'Tools'], ['OFFICE', 'Office'], ['ELECTRONICS', 'Electronics']];
const usd = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });

function messageFor(error, action) {
  if (error.status === 403) return `You do not have permission to ${action}.`;
  if (error.status === 404) return 'That product no longer exists.';
  return `Could not ${action}. Please try again.`;
}

export default function Search({ session, onExpired }) {
  const { token, role } = session;
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('');
  const [page, setPage] = useState(0);
  const [reload, setReload] = useState(0);
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [hidingId, setHidingId] = useState(null);
  const [hideMessage, setHideMessage] = useState(null);
  const requestedQuery = useRef('');

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError('');
    // Only typing is debounced; paging and category changes load at once.
    const delay = query === requestedQuery.current ? 0 : DEBOUNCE_MS;
    const timer = setTimeout(async () => {
      requestedQuery.current = query;
      try {
        const next = await searchProducts({ query, category, page, size: PAGE_SIZE }, token, controller.signal);
        if (controller.signal.aborted) return;
        if (page > 0 && next.items.length === 0 && next.total > 0) {
          setPage(next.totalPages - 1); // e.g. an admin hid the last item on the last page
          return;
        }
        setResult(next);
        setLoading(false);
      } catch (failure) {
        if (controller.signal.aborted) return;
        if (failure.status === 401) return onExpired(token);
        setResult(null);
        setError(messageFor(failure, 'load products'));
        setLoading(false);
      }
    }, delay);
    // Any newer search cancels this one, so a stale response can never update the screen.
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [query, category, page, reload, token]);

  function changeQuery(value) {
    setQuery(value);
    setPage(0);
  }

  function changeCategory(value) {
    setCategory(value);
    setPage(0);
  }

  async function hide(product) {
    setHidingId(product.id);
    setHideMessage(null);
    try {
      await hideProduct(product.id, token);
      setHideMessage({ type: 'success', text: `${product.name} (${product.id}) is now hidden.` });
      setReload(count => count + 1);
    } catch (failure) {
      if (failure.status === 401) return onExpired(token);
      setHideMessage({ type: 'danger', text: messageFor(failure, 'hide this product') });
    } finally {
      setHidingId(null);
    }
  }

  const isAdmin = role === 'ADMIN';
  const lastPage = result ? Math.min(result.totalPages - 1, MAX_PAGE) : 0;
  const pageLimited = result && result.totalPages - 1 > MAX_PAGE;

  return <section aria-label="Product search">
    <div className="row g-3 mb-3">
      <div className="col-md-8">
        <label className="form-label" htmlFor="query">Product name starts with</label>
        <input id="query" type="search" className="form-control" maxLength={80} autoComplete="off"
          value={query} onChange={event => changeQuery(event.target.value)} />
      </div>
      <div className="col-md-4">
        <label className="form-label" htmlFor="category">Category</label>
        <select id="category" className="form-select" value={category} onChange={event => changeCategory(event.target.value)}>
          <option value="">All categories</option>
          {CATEGORIES.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
      </div>
    </div>

    {hideMessage && <div className={`alert alert-${hideMessage.type}`} role={hideMessage.type === 'danger' ? 'alert' : 'status'}>{hideMessage.text}</div>}
    {error && <div className="alert alert-danger d-flex justify-content-between align-items-center" role="alert">
      <span>{error}</span>
      <button type="button" className="btn btn-sm btn-outline-danger" onClick={() => setReload(count => count + 1)}>Retry</button>
    </div>}

    <p role="status" data-testid="search-status" className="text-secondary">
      {loading ? 'Loading products…' : result && (result.total === 0
        ? 'No products match your search.'
        : `${result.total.toLocaleString('en-US')} ${result.total === 1 ? 'product' : 'products'} found`)}
    </p>

    {result && result.items.length > 0 && <div aria-busy={loading} className={loading ? 'opacity-50' : ''}>
      <div className="table-responsive">
        <table className="table align-middle">
          <thead><tr>
            <th scope="col">ID</th><th scope="col">Name</th><th scope="col">Category</th>
            <th scope="col" className="text-end">Price</th>
            {isAdmin && <th scope="col"><span className="visually-hidden">Actions</span></th>}
          </tr></thead>
          <tbody>{result.items.map(product => <tr key={product.id}>
            <td>{product.id}</td><td>{product.name}</td><td>{product.category}</td>
            <td className="text-end">{usd.format(product.priceCents / 100)}</td>
            {isAdmin && <td className="text-end">
              <button type="button" className="btn btn-sm btn-outline-danger" aria-label={`Hide ${product.name} (${product.id})`}
                disabled={loading || hidingId !== null} onClick={() => hide(product)}>
                {hidingId === product.id ? 'Hiding…' : 'Hide'}
              </button>
            </td>}
          </tr>)}</tbody>
        </table>
      </div>
      <nav className="d-flex justify-content-between align-items-center" aria-label="Result pages">
        <button type="button" className="btn btn-outline-primary" disabled={loading || result.page === 0} onClick={() => setPage(result.page - 1)}>Previous</button>
        <span>Page {result.page + 1} of {result.totalPages.toLocaleString('en-US')}</span>
        <button type="button" className="btn btn-outline-primary" disabled={loading || result.page >= lastPage} onClick={() => setPage(result.page + 1)}>Next</button>
      </nav>
      {pageLimited && result.page === MAX_PAGE && <p className="text-secondary mt-2">This is the last page you can open. Narrow your search to see more.</p>}
    </div>}
  </section>;
}
