import React from 'react'

/** Keeps a component error from blanking the whole workbench. */
export class ErrorBoundary extends React.Component {
  constructor (props) {
    super(props)
    this.state = { error: null }
  }

  static getDerivedStateFromError (error) {
    return { error }
  }

  componentDidCatch (error, info) {
    console.error('[quicksilver]', error, info)
  }

  render () {
    if (this.state.error) {
      return (
        <div className="flex h-screen items-center justify-center bg-base-100 p-8 text-base-content">
          <div className="max-w-2xl">
            <h1 className="mb-2 text-lg font-semibold text-error">Workbench error</h1>
            <p className="mb-3 text-sm text-base-content/70">
              A component failed. Reload after fixing the cause; the message is below.
            </p>
            <pre className="max-h-80 overflow-auto rounded-box border border-base-300 bg-base-200 p-3 text-xs">
              {String(this.state.error?.stack ?? this.state.error)}
            </pre>
            <button type="button" className="btn btn-primary btn-sm mt-3" onClick={() => window.location.reload()}>
              Reload
            </button>
          </div>
        </div>
      )
    }
    return this.props.children
  }
}
