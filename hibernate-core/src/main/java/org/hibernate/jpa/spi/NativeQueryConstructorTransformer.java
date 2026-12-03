package org.hibernate.jpa.spi;

import jakarta.annotation.Nonnull;

import java.lang.reflect.Constructor;

import org.hibernate.InstantiationException;
import org.hibernate.accessor.AccessorFactory;
import org.hibernate.accessor.Instantiator;
import org.hibernate.query.TupleTransformer;

/**
 * A {@link TupleTransformer} which packages each native query result in
 * an instance of the result class by calling an appropriate constructor.
 *
 * @implNote The result type must have exactly one constructor with the
 * correct number of parameters. Constructors cannot be disambiguated by
 * parameter type.
 *
 * @since 6.3
 *
 * @author Gavin King
 */
public class NativeQueryConstructorTransformer<T> implements TupleTransformer<T> {

	private final Class<T> resultClass;
	private final AccessorFactory accessorFactory;
	private transient volatile ConstructorAccess<T> constructorAccess;

	@Deprecated(since = "8.0")
	public NativeQueryConstructorTransformer(Class<T> resultClass) {
		this( resultClass, AccessorFactory.reflection() );
	}

	public NativeQueryConstructorTransformer(Class<T> resultClass, AccessorFactory accessorFactory) {
		this.resultClass = resultClass;
		this.accessorFactory = accessorFactory;
	}

	private static String constructorSignature(Constructor<?> ctor) {
		final var signature = new StringBuilder();
		signature.append( ctor.getDeclaringClass().getSimpleName() ).append( "(" );
		final var params = ctor.getParameterTypes();
		for ( int i = 0; i < params.length; i++ ) {
			if ( i > 0 ) {
				signature.append( ", " );
			}
			signature.append( params[i].getSimpleName() );
		}
		signature.append( ")" );
		return signature.toString();
	}

	private ConstructorAccess<T> constructorAccess(Object[] elements) {
		final var cachedAccess = constructorAccess;
		if ( cachedAccess != null ) {
			return cachedAccess;
		}

		Constructor<T> constructor = null;
		try {
			// we cannot be sure of the "true" parameter types
			// of the constructor we're looking for, so we need
			// to do something a bit weird here: match on just
			// the number of parameters
			for ( final var candidate : resultClass.getDeclaredConstructors() ) {
				final var parameterTypes = candidate.getParameterTypes();
				if ( parameterTypes.length == elements.length ) {
					// found a candidate with the right number
					// of parameters
					if ( constructor == null ) {
						constructor = resultClass.getDeclaredConstructor( parameterTypes );
					}
					else {
						// ambiguous, more than one constructor
						// with the right number of parameters
						constructor = null;
						break;
					}
				}
			}
		}
		catch (Exception e) {
			throw new InstantiationException( "Cannot instantiate query result type", resultClass, e );
		}
		if ( constructor == null ) {
			final var message = new StringBuilder();
			message.append( "Result class" )
					.append( " must have exactly one constructor with " )
					.append( elements.length )
					.append( " parameters - found ['" );
			boolean first = true;
			for ( var c : resultClass.getDeclaredConstructors() ) {
				if ( c.getParameterCount() == elements.length ) {
					if ( !first ) {
						message.append( "', '" );
					}
					message.append( constructorSignature( c ) );
					first = false;
				}
			}

			message.append( "'] in" );

			throw new InstantiationException( message.toString(), resultClass );
		}

		final var access = new ConstructorAccess<>( constructor, accessorFactory.instantiator( constructor ) );
		constructorAccess = access;
		return access;
	}

	@Override
	@Nonnull
	public T transformTuple(@Nonnull Object[] tuple, @Nonnull String[] aliases) {
		final var access = constructorAccess( tuple );
		try {
			return access.instantiator().create( tuple );
		}
		catch (Exception e) {
			final var ctor = access.constructor();
			final var message = new StringBuilder();
			message.append( "Could not instantiate query result type - expected '" )
					.append( constructorSignature( ctor ) )
					.append( "' but found '" )
					.append( ctor.getDeclaringClass().getSimpleName() )
					.append( '(' );

			for ( int i = 0; i < tuple.length; i++ ) {
				final Object value = tuple[i];
				if ( i > 0 ) {
					message.append( ", " );
				}
				message.append( value == null ? "null" : value.getClass().getSimpleName() );
			}
			message.append( ")' in" );
			throw new InstantiationException( message.toString(), resultClass, e );
		}
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof NativeQueryConstructorTransformer<?> that
			&& this.resultClass == that.resultClass;
			// should be safe to ignore the cached constructor here
	}

	@Override
	public int hashCode() {
		return resultClass.hashCode();
	}

	private record ConstructorAccess<T>(Constructor<T> constructor, Instantiator<T> instantiator) {
	}
}
